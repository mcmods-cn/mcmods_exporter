package cn.mcmod.wiki.exporter.task;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.util.ComponentLocalizer;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import cn.mcmod.wiki.exporter.util.JsonFiles;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import cn.mcmod.wiki.exporter.stage.ClassicStacks;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.ResourceLocation;
import net.minecraft.item.ItemStack;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class ExportContext {
    private final Minecraft minecraft;
    private final ExportConfig config;
    private final Path root;
    private final ExportReport report;
    private final Map<String, Map<String, String>> translations = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> resolvedTranslations = new LinkedHashMap<>();
    private final List<String> languages;

    public ExportContext(Minecraft minecraft, ExportConfig config, Path root, ExportReport report) {
        this.minecraft = minecraft;
        this.config = config;
        this.root = root.toAbsolutePath().normalize();
        this.report = report;
        this.languages = new ArrayList<>(config.languages());
    }

    public Minecraft minecraft() {
        return minecraft;
    }

    public ExportConfig config() {
        return config;
    }

    public Path root() {
        return root;
    }

    public ExportReport report() {
        return report;
    }

    public Map<String, Map<String, String>> translations() {
        return translations;
    }

    public List<String> languages() {
        return Collections.unmodifiableList(languages);
    }

    public void includeLanguages(Collection<String> discoveredLanguages) {
        LinkedHashSet<String> merged = new LinkedHashSet<>(languages);
        merged.addAll(discoveredLanguages);
        languages.clear();
        languages.addAll(merged.stream().sorted().collect(Collectors.toList()));
        resolvedTranslations.clear();
    }

    public boolean matches(ResourceLocation id) {
        return config.matchesNamespace(id.getNamespace());
    }

    public JsonObject names(String translationKey) {
        JsonObject names = new JsonObject();
        for (String language : languages) {
            String value = translationsFor(language).get(translationKey);
            if (value != null) {
                names.addProperty(language, value);
            }
        }
        return names;
    }

    public JsonObject componentNames(ITextComponent component) {
        JsonObject names = new JsonObject();
        for (String language : languages) {
            names.addProperty(language, ComponentLocalizer.localize(
                component,
                translationsFor(language)
            ));
        }
        return names;
    }

    public String localize(ITextComponent component, String language) {
        return ComponentLocalizer.localize(
            component,
            translationsFor(language)
        );
    }

    private Map<String, String> translationsFor(String language) {
        return resolvedTranslations.computeIfAbsent(language, this::buildTranslationsFor);
    }

    private Map<String, String> buildTranslationsFor(String language) {
        Map<String, String> selected = translations.getOrDefault(language, ImmutableMap.of());
        if ("en_us".equals(language)) {
            return selected;
        }
        Map<String, String> english = translations.getOrDefault("en_us", ImmutableMap.of());
        if (english.isEmpty()) {
            return selected;
        }
        LinkedHashMap<String, String> withFallback = new LinkedHashMap<>(english);
        withFallback.putAll(selected);
        return Collections.unmodifiableMap(withFallback);
    }

    public void writeJson(String relativePath, JsonElement json) throws IOException {
        JsonFiles.write(ExportPaths.safeResolve(root, relativePath), json);
    }

    private final ClassicStacks stacks = new ClassicStacks(this);
    public ClassicStacks stacks() { return stacks; }

    public JsonObject stackJson(ItemStack stack) {
        JsonObject json = new JsonObject();
        if (stack == null || stack.isEmpty()) {
            json.addProperty("empty", true);
            return json;
        }
        json.addProperty("item", stacks.id(stack).toString());
        json.addProperty("count", stack.getCount());
        if (stack.isItemStackDamageable() && stack.getItemDamage() != 0) {
            net.minecraft.nbt.NBTTagCompound tag = stack.hasTagCompound() ? stack.getTagCompound().copy() : new net.minecraft.nbt.NBTTagCompound();
            tag.setInteger("Damage", stack.getItemDamage());
            json.addProperty("nbt_snbt", tag.toString());
        } else if (stack.hasTagCompound()) {
            json.addProperty("nbt_snbt", stack.getTagCompound().toString());
        }
        return json;
    }
}
