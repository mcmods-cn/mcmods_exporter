package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.recipe.IIngredientType;
import mezz.jei.api.ingredients.IIngredientRegistry;
import mezz.jei.api.IJeiRuntime;
import net.minecraft.util.ResourceLocation;
import net.minecraft.client.util.ITooltipFlag;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loader- and mod-independent export for non-item JEI ingredients. This covers
 * Forge fluids as well as mod-defined media such as Mekanism chemicals.
 */
public final class JeiIngredientStage implements ExportStage {
    public static final String ID = "jei_ingredients";

    private final List<Entry> entries = new ArrayList<>();
    private final Map<String, TypeOutput> outputs = new LinkedHashMap<>();
    private final boolean renderImages;
    private IJeiRuntime runtime;
    private int index;
    private boolean indexWritten;

    public JeiIngredientStage(boolean renderImages) {
        this.renderImages = renderImages;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void start(ExportContext context) {
        runtime = McModsJeiPlugin.runtime();
        if (runtime == null) {
            return;
        }
        IIngredientRegistry manager = McModsJeiPlugin.ingredients();
        for (IIngredientType<?> type : manager.getRegisteredIngredientTypes()) {
            if (type == VanillaTypes.ITEM) continue;
            String typeUid = "ingredient_type";
            try {
                typeUid = JeiIngredientCompat.uid(type);
                String typeSlug = safeSlug(typeUid);
                String ingredientClassName = type.getIngredientClass().getName();
                if (!JeiIngredientPolicy.includeInCatalog(typeUid, ingredientClassName)) continue;
                String ingredientKind = JeiIngredientPolicy.kind(typeUid, ingredientClassName);
                String chemicalType = JeiIngredientPolicy.mekanismChemicalType(ingredientClassName);
                IIngredientHelper helper = manager.getIngredientHelper(type);
                IIngredientRenderer renderer = manager.getIngredientRenderer(type);
                List<?> ingredients = new ArrayList<>(manager.getAllIngredients(type));
                ingredients.sort(Comparator.comparing(ingredient -> safeUniqueId(helper, ingredient)));
                for (Object ingredient : ingredients) {
                    try {
                        ResourceLocation resourceId = JeiIngredientCompat.resourceId(helper, ingredient);
                        if (resourceId != null && context.matches(resourceId)) {
                            entries.add(new Entry(
                                typeUid,
                                typeSlug,
                                ingredientKind,
                                chemicalType,
                                helper,
                                renderer,
                                ingredient,
                                resourceId
                            ));
                        }
                    } catch (Throwable throwable) {
                        context.report().error(ID, typeUid + ":resource_id", throwable);
                    }
                }
            } catch (Throwable throwable) {
                context.report().error(ID, typeUid, throwable);
            }
        }
        entries.sort(Comparator.comparing((Entry entry) -> entry.typeUid)
            .thenComparing(entry -> entry.resourceId.toString())
            .thenComparing(entry -> safeUniqueId(entry.helper, entry.ingredient)));
    }

    @Override
    public StageResult step(ExportContext context) throws Exception {
        if (runtime == null || index >= entries.size()) {
            writeIndex(context);
            return StageResult.DONE;
        }
        Entry entry = entries.get(index++);
        try {
            exportEntry(context, entry);
            context.report().addCount(ID, "ingredients", 1);
        } catch (Throwable throwable) {
            context.report().error(ID, entry.typeUid + ":" + entry.resourceId, throwable);
        }
        if (index >= entries.size()) {
            writeIndex(context);
            return StageResult.DONE;
        }
        return StageResult.MORE_WORK;
    }

    @SuppressWarnings({"rawtypes", "unchecked", "removal"})
    private void exportEntry(ExportContext context, Entry entry) throws Exception {
        IIngredientHelper helper = entry.helper;
        IIngredientRenderer renderer = entry.renderer;
        Object ingredient = entry.ingredient;
        String uniqueId = safeUniqueId(helper, ingredient);
        String hash = shortHash(uniqueId);

        JsonObject json = new JsonObject();
        json.addProperty("ingredient_kind", entry.ingredientKind);
        if (entry.chemicalType != null) {
            json.addProperty("chemical_family", "mekanism");
            json.addProperty("chemical_type", entry.chemicalType);
        }
        json.addProperty("resource_location", entry.resourceId.toString());
        json.addProperty("unique_id", uniqueId);
        JeiIngredientCompat.writeStackData(json, ingredient);
        // The strict catalog schema carries NBT in unique_id. Bindings keep the original SNBT.
        json.remove("nbt_snbt");
        json.remove("aspects");
        JsonObject names = new JsonObject();
        if (entry.ingredientKind.equals("fluid")) {
            String translationKey = ingredient instanceof net.minecraftforge.fluids.FluidStack
                ? RegistryDataStage.fluidKey(context, ((net.minecraftforge.fluids.FluidStack) ingredient).getFluid())
                : firstFluidTranslationKey(context, entry.resourceId);
            JsonObject translated = context.names(translationKey);
            if (translated.size() > 0) {
                json.addProperty("translation_key", translationKey);
                names = translated;
            }
        }
        try {
            List<String> tooltip = renderer.getTooltip(context.minecraft(), ingredient, ITooltipFlag.TooltipFlags.NORMAL);
            if (names.size() == 0 && !tooltip.isEmpty()) {
                names.addProperty(context.minecraft().gameSettings.language.toLowerCase(Locale.ROOT), tooltip.get(0));
            }
        } catch (Throwable throwable) {
            context.report().error(ID, entry.resourceId + ":tooltip", throwable);
        }
        json.add("names", names);

        JsonArray tags = new JsonArray();
        try {
            ((java.util.Collection<String>) helper.getOreDictNames(ingredient)).stream().map(TagStage::idFor).distinct().sorted().forEach(tags::add);
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
        }
        json.add("tags", tags);

        JsonObject icons = new JsonObject();
        if (renderImages) {
            // The JEI 4 catalog renderer always uses a 16 x 16 ingredient cell.
            int logicalSize = 16;
            for (int size : context.config().imageSizes()) {
                Path path = ingredientIconPath(context, entry, hash, size);
                OffscreenRenderer.renderGui(
                    size,
                    size,
                    logicalSize,
                    logicalSize,
                    path,
                    () -> renderer.render(context.minecraft(), 0, 0, ingredient)
                );
                icons.addProperty(Integer.toString(size), relative(context, path));
                context.report().addCount(ID, "images", 1);
            }
        }
        json.add("icons", icons);
        outputs.computeIfAbsent(
            entry.typeUid,
            ignored -> new TypeOutput(
                entry.typeUid,
                entry.typeSlug,
                entry.ingredientKind,
                entry.chemicalType
            )
        )
            .entries().add(json);
    }

    private void writeIndex(ExportContext context) throws Exception {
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

    private static Path ingredientIconPath(ExportContext context, Entry entry, String hash, int size) {
        Path base = context.root().resolve("ingredients")
            .resolve(entry.typeSlug)
            .resolve(Integer.toString(size))
            .resolve(entry.resourceId.getNamespace());
        return ExportPaths.safeResolve(base, entry.resourceId.getPath() + "--" + hash + ".png");
    }

    private static String firstFluidTranslationKey(ExportContext context, ResourceLocation id) {
        List<String> candidates = ImmutableList.of(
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

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static String safeUniqueId(IIngredientHelper helper, Object ingredient) {
        try {
            String uid = helper.getUniqueId(ingredient);
            if (uid != null && !uid.isEmpty()) return uid;
            return JeiIngredientCompat.resourceId(helper, ingredient).toString();
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
            try {
                return JeiIngredientCompat.resourceId(helper, ingredient).toString();
            } catch (Throwable fallbackFailure) {
                ExportReport.rethrowFatal(fallbackFailure);
                return String.valueOf(ingredient);
            }
        }
    }

    private static String safeSlug(String value) {
        String slug = value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]+", "_");
        if (slug.length() <= 72) {
            return slug;
        }
        return slug.substring(0, 56) + "_" + shortHash(value);
    }

    private static String shortHash(String value) {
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

    private static String relative(ExportContext context, Path path) {
        return context.root().relativize(path).toString().replace('\\', '/');
    }

    @Override
    public String progress() {
        return index + "/" + entries.size();
    }

    @SuppressWarnings("rawtypes")
    private static final class Entry {
        private final String typeUid;
        private final String typeSlug;
        private final String ingredientKind;
        private final String chemicalType;
        private final IIngredientHelper helper;
        private final IIngredientRenderer renderer;
        private final Object ingredient;
        private final ResourceLocation resourceId;

        private Entry(String typeUid, String typeSlug, String ingredientKind, String chemicalType,
                      IIngredientHelper helper, IIngredientRenderer renderer, Object ingredient, ResourceLocation resourceId) {
            this.typeUid = typeUid;
            this.typeSlug = typeSlug;
            this.ingredientKind = ingredientKind;
            this.chemicalType = chemicalType;
            this.helper = helper;
            this.renderer = renderer;
            this.ingredient = ingredient;
            this.resourceId = resourceId;
        }
    }

    private static final class TypeOutput {
        private final String uid;
        private final String slug;
        private final String kind;
        private final String chemicalType;
        private final JsonArray entries;

        private TypeOutput(String uid, String slug, String kind, String chemicalType, JsonArray entries) {
            this.uid = uid;
            this.slug = slug;
            this.kind = kind;
            this.chemicalType = chemicalType;
            this.entries = entries;
        }

        public String uid() { return uid; }
        public String slug() { return slug; }
        public String kind() { return kind; }
        public String chemicalType() { return chemicalType; }
        public JsonArray entries() { return entries; }
        private TypeOutput(String uid, String slug, String kind, String chemicalType) {
            this(uid, slug, kind, chemicalType, new JsonArray());
        }
    }
}
