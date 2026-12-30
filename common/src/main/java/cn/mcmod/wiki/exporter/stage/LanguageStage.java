package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.resources.*;
import net.minecraft.util.ResourceLocation;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.Locale;
import java.util.regex.*;
import java.util.zip.ZipFile;

/** Index active packs once. Only read the requested language on each export step. */
public final class LanguageStage implements ExportStage {
    public static final String ID = "languages";
    private static final Pattern FILE = Pattern.compile("^assets/([^/]+)/lang/([A-Za-z0-9_-]+)\\.lang$");
    private static final Pattern NUMERIC = Pattern.compile("%(\\d+\\$)?[\\d.]*[df]");
    private final Map<String,List<IResourcePack>> domains = new LinkedHashMap<>();
    private final JsonArray languageIndex = new JsonArray();
    private int nextLocale;
    private IResourceManager manager;

    @Override public String id() { return ID; }

    static Map<String,String> parse(InputStream stream) throws IOException {
        BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        Map<String,String> result = new LinkedHashMap<>();
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.startsWith("\ufeff")) line = line.substring(1);
            if (line.startsWith("#") || line.isEmpty()) continue;
            int split = line.indexOf('=');
            if (split <= 0) continue;
            String value = NUMERIC.matcher(line.substring(split + 1)).replaceAll("%$1s");
            result.put(line.substring(0, split), value);
        }
        return result;
    }

    static String normalize(String locale) {
        return locale.replace('-', '_').toLowerCase(Locale.ROOT);
    }

    static List<String> paths(String locale) {
        String[] parts = locale.split("_", 2);
        String lower = "lang/" + locale + ".lang";
        if (parts.length == 1) return Collections.singletonList(lower);
        return Arrays.asList("lang/" + parts[0] + "_" + parts[1].toUpperCase(Locale.ROOT) + ".lang", lower);
    }

    @Override public void start(ExportContext context) {
        Set<String> locales = new TreeSet<>();
        context.minecraft().getLanguageManager().getLanguages().forEach(l -> locales.add(normalize(l.getLanguageCode())));
        prepare(context, context.minecraft().getResourceManager(), locales);
    }

    void prepare(ExportContext context, IResourceManager manager, Set<String> locales) {
        this.manager = manager;
        Set<File> indexed = new HashSet<>();
        List<String> names = new ArrayList<>(manager.getResourceDomains());
        names.sort(Comparator.comparing((String name) -> context.config().matchesNamespace(name)).thenComparing(name -> name));
        Map<String,FallbackResourceManager> stacks = ClassicAccess.field(manager, "domainResourceManagers", "field_110548_a");
        for (String name : names) {
            List<IResourcePack> packs = stacks == null ? null :
                ClassicAccess.field(stacks.get(name), "resourcePacks", "field_110540_a");
            domains.put(name, packs);
            if (packs == null || !context.config().matchesNamespace(name)) continue;
            for (IResourcePack pack : packs) {
                File file = ClassicAccess.field(pack, "resourcePackFile", "field_110597_b");
                if (file == null || !indexed.add(file)) continue;
                try {
                    if (file.isDirectory()) {
                        for (String ns : pack.getResourceDomains()) {
                            File[] files = new File(file, "assets/" + ns + "/lang").listFiles();
                            if (files != null) for (File f : files) discover(context, locales, "assets/" + ns + "/lang/" + f.getName());
                        }
                    } else if (file.isFile()) {
                        try (ZipFile zip = new ZipFile(file)) {
                            zip.stream().forEach(e -> discover(context, locales, e.getName()));
                        }
                    }
                } catch (IOException failure) { context.report().error(ID, "locale_discovery", failure); }
            }
        }
        context.includeLanguages(locales);
    }

    private static void discover(ExportContext context, Set<String> locales, String path) {
        Matcher match = FILE.matcher(path);
        if (match.matches() && context.config().matchesNamespace(match.group(1))) locales.add(normalize(match.group(2)));
    }

    // ResourceLocation lowercases its path. Old packs may use en_US even in case-sensitive ZIPs.
    static ResourceLocation location(String ns, String originalPath) {
        return new ResourceLocation(ns, originalPath) {
            @Override public String getPath() { return originalPath; }
        };
    }

    @Override public StageResult step(ExportContext context) throws IOException {
        if (nextLocale < context.languages().size()) {
            String locale = context.languages().get(nextLocale++);
            Map<String,String> all = new LinkedHashMap<>(), selected = new TreeMap<>();
            for (Map.Entry<String,List<IResourcePack>> domain : domains.entrySet()) {
                String ns = domain.getKey();
                Map<String,String> merged = new LinkedHashMap<>();
                // Keep casing inside the pack loop. A high-priority mixed-case file beats a lowercase base file.
                if (domain.getValue() != null) {
                    for (IResourcePack pack : domain.getValue()) {
                        for (String path : paths(locale)) {
                            ResourceLocation id = location(ns, path);
                            try {
                                if (pack.resourceExists(id)) {
                                    try (InputStream stream = pack.getInputStream(id)) { merged.putAll(parse(stream)); }
                                }
                            } catch (Throwable failure) { context.report().error(ID, id, failure); }
                        }
                    }
                } else {
                    for (String path : paths(locale)) {
                        ResourceLocation id = location(ns, path);
                        try {
                            for (IResource resource : manager.getAllResources(id)) {
                                try (IResource close = resource) { merged.putAll(parse(close.getInputStream())); }
                            }
                        } catch (FileNotFoundException missing) {
                            // Most mods ship only a small subset of the client's locales.
                        } catch (Throwable failure) { context.report().error(ID, id, failure); }
                    }
                }
                all.putAll(merged);
                if (context.config().matchesNamespace(ns)) selected.putAll(merged);
            }
            context.translations().put(locale, all);
            JsonObject output = new JsonObject(), values = new JsonObject(), summary = new JsonObject();
            selected.forEach(values::addProperty);
            output.addProperty("schema_version", "mcmods-language/v1");
            output.addProperty("locale", locale);
            output.add("translations", values);
            output.addProperty("translation_count", values.size());
            context.writeJson("translations/" + locale + ".json", output);
            summary.addProperty("locale", locale);
            summary.addProperty("translation_count", values.size());
            languageIndex.add(summary);
            context.report().addCount(ID, "translations", values.size());
            context.report().addCount(ID, "locales", 1);
            return StageResult.MORE_WORK;
        }
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-languages/v1");
        index.addProperty("count", languageIndex.size());
        index.add("languages", languageIndex);
        context.writeJson("translations/languages.json", index);
        return StageResult.DONE;
    }
}
