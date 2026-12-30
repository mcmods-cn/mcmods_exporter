package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Shared ingredient index, names and deterministic icon paths for both viewers. */
class IngredientCatalog {
    static final String ID = "jei_ingredients";
    private final Map<String, TypeOutput> outputs = new java.util.TreeMap<>();
    private boolean indexWritten;

    void add(String uid, String kind, String chemicalType, JsonObject json) {
        outputs.computeIfAbsent(uid, ignored -> new TypeOutput(uid, safeSlug(uid), kind, chemicalType))
            .entries().add(json);
    }

    void writeIndex(ExportContext context) throws Exception {
        if (indexWritten) {
            return;
        }
        indexWritten = true;
        JsonArray types = new JsonArray();
        int exportedCount = 0;
        for (TypeOutput output : outputs.values()) {
            JsonObject type = new JsonObject();
            type.addProperty("ingredient_type", output.uid());
            type.addProperty("ingredient_kind", output.kind());
            if (output.chemicalType() != null) {
                type.addProperty("chemical_family", "mekanism");
                type.addProperty("chemical_type", output.chemicalType());
            }
            type.addProperty("path_key", output.slug());
            type.addProperty("count", output.entries().size());
            type.add("entries", output.entries());
            types.add(type);
            exportedCount += output.entries().size();
        }
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-ingredients/v1");
        root.addProperty("type_count", types.size());
        root.addProperty("ingredient_count", exportedCount);
        root.add("types", types);
        context.writeJson("ingredients/ingredients.json", root);
        context.report().addCount(ID, "types", types.size());
    }

    static Path ingredientIconPath(ExportContext context, String slug, ResourceLocation resource, String uniqueId, int size) {
        Path base = context.root().resolve("ingredients").resolve(slug)
            .resolve(Integer.toString(size)).resolve(resource.getNamespace());
        return ExportPaths.safeResolve(base, resource.getPath() + "--" + shortHash(uniqueId) + ".png");
    }

    static String firstFluidTranslationKey(ExportContext context, ResourceLocation id) {
        List<String> candidates = List.of(
            "fluid." + id.getNamespace() + "." + id.getPath().replace('/', '.'),
            "block." + id.getNamespace() + "." + id.getPath().replace('/', '.')
        );
        for (String candidate : candidates) {
            if (context.names(candidate).size() > 0) {
                return candidate;
            }
        }
        return candidates.get(0);
    }

    static String safeSlug(String value) {
        String slug = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "_");
        if (slug.isEmpty() || slug.equals(".") || slug.equals("..")) {
            return "ingredient_" + shortHash(value);
        }
        if (slug.length() <= 72) {
            return slug;
        }
        return slug.substring(0, 56) + "_" + shortHash(value);
    }

    static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder(12);
            for (int index = 0; index < 6; index++) {
                output.append(String.format(Locale.ROOT, "%02x", digest[index]));
            }
            return output.toString();
        } catch (Exception exception) {
            return Integer.toUnsignedString(value.hashCode(), 16);
        }
    }

    static String relative(ExportContext context, Path path) {
        return context.root().relativize(path).toString().replace('\\', '/');
    }

    private record TypeOutput(String uid, String slug, String kind, String chemicalType, JsonArray entries) {
        private TypeOutput(String uid, String slug, String kind, String chemicalType) {
            this(uid, slug, kind, chemicalType, new JsonArray());
        }
    }
}
