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
import net.minecraft.item.crafting.IRecipe;
import mezz.jei.api.recipe.IRecipeWrapper;
import mezz.jei.api.recipe.wrapper.ICraftingRecipeWrapper;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.gui.IDrawable;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.recipe.IIngredientType;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.ingredients.IIngredientRegistry;
import mezz.jei.api.IJeiRuntime;
import java.awt.Rectangle;
import net.minecraft.util.ResourceLocation;
import net.minecraft.item.ItemStack;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Exports one ingredient-free GUI background per layout template together with
 * one deduplicated slot-template collection per JEI RecipeType. Recipe files
 * only bind ingredients to stable slot IDs; the website resolves coordinates
 * through the referenced template and draws separately exported icons.
 */
public final class JeiRecipeGuiStage implements ExportStage {
    public static final String ID = "jei_recipe_gui";
    private static final int IMAGE_SCALE = 1;

    @FunctionalInterface
    interface BackgroundRenderer {
        BufferedImage render(int width, int height, Runnable draw) throws Exception;
    }

    private final BackgroundRenderer renderer;
    private final Function<ExportContext, String> renderLocale;

    public JeiRecipeGuiStage() {
        this(OffscreenRenderer::renderJei,
            context -> context.minecraft().getLanguageManager().getCurrentLanguage().getLanguageCode().toLowerCase(Locale.ROOT));
    }

    JeiRecipeGuiStage(BackgroundRenderer renderer, Function<ExportContext, String> renderLocale) {
        this.renderer = renderer;
        this.renderLocale = renderLocale;
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Set<String> renderedTemplates = new HashSet<>();
    private final Map<String, LinkedHashMap<String, JsonObject>> templatesByCategory = new HashMap<>();
    private final Map<String, JsonArray> recipesByCategory = new HashMap<>();
    private final Map<String, JsonObject> categoryMetadataById = new HashMap<>();
    private final Map<String, JsonObject> recipeIndexByKey = new HashMap<>();
    private JsonArray categoryIndex = new JsonArray();
    private JsonArray recipeIndex = new JsonArray();
    private JsonObject filterSummary = new JsonObject();
    private IJeiRuntime runtime;
    private int index;
    private boolean outputsWritten;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void start(ExportContext context) throws Exception {
        entries.clear();
        renderedTemplates.clear();
        templatesByCategory.clear();
        recipesByCategory.clear();
        categoryMetadataById.clear();
        recipeIndexByKey.clear();
        categoryIndex = new JsonArray();
        recipeIndex = new JsonArray();
        filterSummary = new JsonObject();
        index = 0;
        outputsWritten = false;
        runtime = McModsJeiPlugin.runtime();
        if (runtime == null) {
            context.report().addCount(ID, "runtime_unavailable", 1);
            return;
        }
        List<Entry> discovered = discover(context, runtime.getRecipeRegistry());

        List<JeiRecipeSelection.Candidate> candidates = discovered.stream()
            .filter(entry -> !context.config().excludesRecipeType(entry.type.toString()))
            .map(entry -> new JeiRecipeSelection.Candidate(
                entry.ordinal,
                entry.type.toString(),
                entry.recipeId.toString(),
                entry.canonicalRecipeId,
                entry.underlyingRecipeTypeId
            ))
            .collect(Collectors.toList());
        JeiRecipeSelection.Result selection = JeiRecipeSelection.select(candidates, context.config().namespaces());
        Map<String, Integer> excludedByReason = new HashMap<>();
        Map<String, Map<String, Integer>> excludedByCategory = new HashMap<>();
        Map<String, Integer> categoryCounts = new HashMap<>();
        Map<String, Entry> categoryRepresentatives = new HashMap<>();
        int templateOnlyPresentationCount = 0;
        for (Entry exportEntry : discovered) {
            String categoryId = exportEntry.type.toString();
            String exclusion = context.config().excludesRecipeType(categoryId)
                ? "configured_recipe_type_exclusion"
                : selection.exclusions().get(exportEntry.ordinal);
            if (exclusion != null) {
                excludedByReason.merge(exclusion, 1, Integer::sum);
                excludedByCategory.computeIfAbsent(
                    exportEntry.type.toString(),
                    ignored -> new HashMap<>()
                ).merge(exclusion, 1, Integer::sum);
                context.report().addCount(ID, "excluded_" + exclusion, 1);
                continue;
            }
            entries.add(exportEntry);
            categoryCounts.merge(categoryId, 1, Integer::sum);
            categoryRepresentatives.putIfAbsent(categoryId, exportEntry);

            if (context.config().exportsRecipeTypeTemplatesOnly(categoryId)) {
                templateOnlyPresentationCount++;
                context.report().addCount(ID, "template_only_recipe_presentations", 1);
                continue;
            }

            JsonObject recipeJson = new JsonObject();
            recipeJson.addProperty("recipe_type_id", categoryId);
            addRecipeIdentity(recipeJson, exportEntry);
            writeLayout(context, recipeJson, exportEntry);
            recipeJson.addProperty("recipe_key", recipeKey(exportEntry));
            recipeJson.addProperty(
                "template_collection",
                relative(context, templateCollectionPath(context, exportEntry.type))
            );
            recipeJson.addProperty(
                "recipe_collection",
                relative(context, recipeCollectionPath(context, exportEntry.type))
            );
            recipeJson.addProperty("layout_available", false);
            recipeJson.addProperty("background_available", false);
            recipeIndex.add(recipeJson);
            recipeIndexByKey.put(recipeIndexKey(exportEntry), recipeJson);
        }

        List<String> categoryIds = new ArrayList<>(categoryRepresentatives.keySet());
        categoryIds.sort(String::compareTo);
        for (String categoryId : categoryIds) {
            Entry representative = categoryRepresentatives.get(categoryId);
            ResourceLocation type = representative.type;
            Category category = representative.category;
            templatesByCategory.putIfAbsent(categoryId, new LinkedHashMap<>());
            recipesByCategory.putIfAbsent(categoryId, new JsonArray());
            JsonObject categoryJson = new JsonObject();
            categoryJson.addProperty("recipe_type_id", categoryId);
            try {
                String title = category.value.getTitle();
                categoryJson.addProperty("title_component", net.minecraft.util.text.ITextComponent.Serializer.componentToJson(
                    new net.minecraft.util.text.TextComponentString(title)));
                categoryJson.add("title_names", titleNames(title, renderLocale.apply(context)));
            } catch (Throwable failure) {
                context.report().error(ID, categoryId + ":title", failure);
                categoryJson.add("title_names", new JsonObject());
            }
            categoryJson.addProperty("width", category.width);
            categoryJson.addProperty("height", category.height);
            boolean templatesOnly = context.config().exportsRecipeTypeTemplatesOnly(categoryId);
            categoryJson.addProperty("export_mode", templatesOnly ? "templates_only" : "full");
            categoryJson.addProperty("recipes_omitted", templatesOnly);
            categoryJson.addProperty("source_recipe_count", categoryCounts.get(categoryId));
            categoryJson.addProperty("recipe_count", templatesOnly ? 0 : categoryCounts.get(categoryId));
            categoryJson.addProperty("template_collection", relative(context, templateCollectionPath(context, type)));
            categoryJson.addProperty("recipe_collection", relative(context, recipeCollectionPath(context, type)));
            categoryJson.addProperty("image_scale", IMAGE_SCALE);
            categoryJson.add("canvas", rect(0, 0, category.width, category.height));
            JsonArray catalysts = serializeRecipeCatalysts(context, category);
            categoryJson.addProperty("catalyst_count", catalysts.size());
            categoryJson.add("catalysts", catalysts);
            categoryIndex.add(categoryJson);
            categoryMetadataById.put(categoryId, categoryJson);
        }
        filterSummary = filterSummary(
            discovered.size(),
            recipeIndex.size(),
            entries.size(),
            excludedByReason,
            excludedByCategory
        );
        filterSummary.addProperty("template_only_recipe_presentations", templateOnlyPresentationCount);
        filterSummary.add("configured_excluded_recipe_type_ids", stringArray(context.config().excludedRecipeTypes()));
        filterSummary.add("configured_template_only_recipe_type_ids", stringArray(context.config().templateOnlyRecipeTypes()));
    }

    @SuppressWarnings("unchecked")
    private static List<Entry> discover(ExportContext context, IRecipeRegistry manager) {
        List<Category> categories = new ArrayList<>();
        try {
            manager.getRecipeCategories().forEach(category -> {
                try {
                    ResourceLocation type = categoryId(category.getUid(), category.getModName());
                    // Resolve IDs and paths inside the per-category boundary, before sorting.
                    templateCollectionPath(context, type);
                    recipeCollectionPath(context, type);
                    IDrawable background = category.getBackground();
                    int width = background.getWidth();
                    int height = background.getHeight();
                    if (width <= 0 || height <= 0) {
                        throw new IllegalArgumentException("Invalid JEI category background");
                    }
                    categories.add(new Category(type, category, background, width, height));
                } catch (Throwable failure) {
                    context.report().error(ID, "category", failure);
                }
            });
        } catch (Throwable failure) {
            context.report().error(ID, "category_lookup", failure);
        }
        categories.sort(Comparator.comparing(category -> category.type.toString()));
        List<Entry> discovered = new ArrayList<>();
        for (Category category : categories) {
            ResourceLocation type = category.type;
            try {
                Iterator<?> recipes = manager.getRecipeWrappers(category.value).iterator();
                int index = 0;
                while (recipes.hasNext()) {
                    IRecipeWrapper recipe = (IRecipeWrapper) recipes.next();
                    int localIndex = index++;
                    try {
                        RecipeId id = recipeId(context, category, recipe, localIndex);
                        String underlyingType = null;
                        try {
                            underlyingType = underlyingRecipeTypeId(recipe);
                        } catch (Throwable failure) {
                            context.report().error(ID, type + ":underlying_type", failure);
                        }
                        discovered.add(new Entry(discovered.size(), type, category, recipe, localIndex,
                            id.value, id.source, id.canonical, underlyingType));
                    } catch (Throwable failure) {
                        context.report().error(ID, type + "#" + localIndex, failure);
                    }
                }
            } catch (Throwable failure) {
                context.report().error(ID, type + ":lookup", failure);
            }
        }
        return discovered;
    }

    private static void writeLayout(ExportContext context, JsonObject json, Entry entry) {
        try {
            IRecipe inner = unwrap(entry.recipe);
            if (inner != null) RecipeLayoutNormalizer.write(json, inner);
            else if (entry.recipe instanceof mezz.jei.api.recipe.wrapper.IShapedCraftingRecipeWrapper) {
                RecipeLayoutNormalizer.writeShapedWrapper(json);
            }
            else RecipeLayoutNormalizer.writeType(json, entry.type.toString());
        } catch (Throwable failure) {
            context.report().error(ID, entry.type + ":layout_kind", failure);
            RecipeLayoutNormalizer.write(json, null);
        }
    }

    @Override
    public StageResult step(ExportContext context) {
        if (runtime == null) {
            return StageResult.DONE;
        }
        if (index >= entries.size()) {
            writeOutputs(context);
            return StageResult.DONE;
        }
        Entry entry = entries.get(index++);
        try {
            boolean includeRecipeBindings = !context.config().exportsRecipeTypeTemplatesOnly(entry.type.toString());
            renderEntry(context, entry, includeRecipeBindings);
            context.report().addCount(
                ID,
                includeRecipeBindings ? "recipe_bindings" : "template_only_layout_samples",
                1
            );
        } catch (Throwable throwable) {
            context.report().error(ID, entry.type + "#" + entry.index, throwable);
        }
        if (index >= entries.size()) {
            writeOutputs(context);
            return StageResult.DONE;
        }
        return StageResult.MORE_WORK;
    }

    @SuppressWarnings({"rawtypes", "unchecked", "removal"})
    private void renderEntry(ExportContext context, Entry entry, boolean includeRecipeBindings) throws Exception {
        JeiLayoutCapture layout = new JeiLayoutCapture(McModsJeiPlugin.ingredients(),
            failure -> context.report().error(ID, recipeKey(entry) + ":slot", failure));
        layout.capture(entry.category.value, entry.recipe);

        int canvasWidth = entry.category.width;
        int canvasHeight = entry.category.height;
        JsonArray serializedSlots = serializeSlots(context, layout, McModsJeiPlugin.ingredients());
        JeiSlotSemantics.enrich(serializedSlots, ImmutableList.of());
        // Identical geometry may carry different energy labels, arrows or tank frames.
        BufferedImage image = renderer.render(canvasWidth, canvasHeight,
            () -> layout.draw(context.minecraft(), entry.recipe, entry.category.background));
        JeiLayoutTemplateJson.prepareForImport(serializedSlots, canvasWidth, canvasHeight);
        JeiLayoutTemplateJson.Split split = JeiLayoutTemplateJson.split(serializedSlots, image);
        String key = entry.type + "|" + split.templateId();
        if (!renderedTemplates.contains(key)) {
            OffscreenRenderer.write(image, templateBackgroundPath(context, entry.type, split.templateId()));
            renderedTemplates.add(key);
            context.report().addCount(ID, "template_backgrounds", 1);
        }

        String categoryId = entry.type.toString();
        LinkedHashMap<String, JsonObject> templates = templatesByCategory.computeIfAbsent(
            categoryId,
            ignored -> new LinkedHashMap<>()
        );
        if (!templates.containsKey(split.templateId())) {
            JsonObject template = new JsonObject();
            template.addProperty("schema_version", "mcmods-jei-layout-template/v2");
            template.addProperty("template_id", split.templateId());
            template.addProperty(
                "background",
                relative(context, templateBackgroundPath(context, entry.type, split.templateId()))
            );
            template.addProperty("background_contains_ingredients", false);
            template.addProperty("slot_count", split.templateSlots().size());
            template.add("slots", split.templateSlots());
            templates.put(split.templateId(), template);
            context.report().addCount(ID, "layout_templates", 1);
        } else {
            mergeTemplateSemantics(
                templates.get(split.templateId()).getAsJsonArray("slots"),
                split.templateSlots()
            );
            context.report().addCount(ID, "layout_template_reuses", 1);
        }

        if (!includeRecipeBindings) {
            return;
        }

        JsonObject recipeBindings = new JsonObject();
        recipeBindings.addProperty("schema_version", "mcmods-jei-recipe-bindings/v2");
        recipeBindings.addProperty("recipe_type_id", categoryId);
        addRecipeIdentity(recipeBindings, entry);
        writeLayout(context, recipeBindings, entry);
        if (layout.shapeless()) RecipeLayoutNormalizer.applyJeiShapeless(recipeBindings);
        recipeBindings.addProperty("recipe_key", recipeKey(entry));
        recipeBindings.addProperty("template_id", split.templateId());
        recipeBindings.addProperty("render_locale", renderLocale.apply(context));
        JsonObject parameters = RecipeParameterExtractor.extract(entry.recipe);
        IRecipe inner = unwrap(entry.recipe);
        if (inner != null) {
            RecipeParameterExtractor.extract(inner).entrySet().forEach(parameter -> {
                if (!parameters.has(parameter.getKey())) parameters.add(parameter.getKey(), parameter.getValue());
            });
        }
        recipeBindings.addProperty("parameter_count", parameters.size());
        recipeBindings.add("parameters", parameters);
        recipeBindings.addProperty("binding_count", split.bindings().size());
        recipeBindings.add("bindings", split.bindings());
        recipesByCategory.computeIfAbsent(categoryId, ignored -> new JsonArray()).add(recipeBindings);

        JsonObject indexEntry = recipeIndexByKey.get(recipeIndexKey(entry));
        if (indexEntry != null) {
            if (layout.shapeless()) RecipeLayoutNormalizer.applyJeiShapeless(indexEntry);
            indexEntry.addProperty("template_id", split.templateId());
            indexEntry.addProperty(
                "background",
                relative(context, templateBackgroundPath(context, entry.type, split.templateId()))
            );
            indexEntry.addProperty("layout_available", true);
            indexEntry.addProperty("background_available", true);
        }
    }

    static JsonArray serializeSlots(ExportContext context, JeiLayoutCapture layout, IIngredientRegistry manager) {
        JsonArray slots = new JsonArray();
        for (JeiLayoutCapture.Slot<?> captured : layout.slots()) {
            JsonObject json = new JsonObject();
            json.addProperty("index", slots.size());
            String jeiRole = captured.isInput() ? "input" : "output";
            json.addProperty("role", jeiRole);
            json.addProperty("jei_role", jeiRole);
            if (captured.capacityMb != null) {
                json.addProperty("capacity_mb", captured.capacityMb);
                json.addProperty("show_capacity", captured.showCapacity);
            }
            writeSlotGeometry(json, captured.rect(), captured.visualRect());

            JsonArray alternatives = serializeAlternatives(context, manager, captured);
            json.addProperty("clickable", alternatives.size() > 0);
            json.add("alternatives", alternatives);
            if (captured.type() == VanillaTypes.ITEM && captured.getAllIngredients().size() > 1) {
                try {
                    addEquivalentTag(json, captured.getAllIngredients());
                } catch (Throwable failure) {
                    context.report().error(ID, "slot_" + slots.size() + ":tag", failure);
                }
            }
            JsonArray tooltip = new JsonArray();
            try {
                for (String text : captured.tooltip()) {
                    JsonObject line = new JsonObject();
                    line.addProperty("text", text);
                    tooltip.add(line);
                }
            } catch (Throwable failure) {
                context.report().error(ID, "slot_" + slots.size() + ":tooltip", failure);
            }
            json.add("_jei_tooltip", tooltip);
            slots.add(json);
        }
        return slots;
    }

    private static <T> JsonArray serializeAlternatives(ExportContext context, IIngredientRegistry manager,
                                                       JeiLayoutCapture.Slot<T> slot) {
        JsonArray alternatives = new JsonArray();
        for (T ingredient : slot.getAllIngredients()) {
            try {
                alternatives.add(serializeTypedIngredient(context, manager, slot.type(), ingredient));
            } catch (Throwable failure) {
                context.report().error(ID, "slot_" + slot.index + ":alternative", failure);
            }
        }
        return alternatives;
    }

    private static void addEquivalentTag(JsonObject json, List<?> alternatives) {
        String tag = TagStage.equivalent(alternatives);
        if (tag != null) json.addProperty("item_tag_equivalent", tag);
    }

    private JsonArray serializeRecipeCatalysts(ExportContext context, Category category) {
        List<JsonObject> catalysts = new ArrayList<>();
        IIngredientRegistry manager = McModsJeiPlugin.ingredients();
        try {
            for (Object ingredient : runtime.getRecipeRegistry().getRecipeCatalysts(category.value)) {
                try {
                    catalysts.add(serializeTypedIngredient(context, manager, manager.getIngredientType(ingredient), ingredient));
                } catch (Throwable failure) {
                    context.report().error(ID, category.type + ":catalyst", failure);
                }
            }
        } catch (Throwable failure) {
            context.report().error(ID, category.type + ":catalysts", failure);
        }
        return JeiIngredientJson.stableUnique(catalysts);
    }

    private static <T> JsonObject serializeTypedIngredient(ExportContext context, IIngredientRegistry manager, IIngredientType<T> type, T ingredient) {
        JsonObject json = new JsonObject();
        IIngredientHelper<T> helper = manager.getIngredientHelper(type);
        json.addProperty("type", JeiIngredientCompat.uid(type));
        try {
            json.addProperty("resource_location", JeiIngredientCompat.resourceId(helper, ingredient).toString());
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
            json.addProperty("resource_location_unavailable", true);
        }
        try {
            json.addProperty("unique_id", helper.getUniqueId(ingredient));
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
            json.addProperty("unique_id_unavailable", true);
        }
        JeiIngredientCompat.writeStackData(json, ingredient);

        if (ingredient instanceof ItemStack) {
            ItemStack stack = (ItemStack) ingredient;
            JsonObject stackJson = context.stackJson(stack);
            json.addProperty("metadata", stack.getItemDamage());
            json.addProperty("registry_id", stack.getItem().getRegistryName().toString());
            stackJson.entrySet().forEach(entry -> json.add(entry.getKey(), entry.getValue()));
        }
        return json;
    }

    private static JsonObject titleNames(String title, String language) {
        JsonObject names = new JsonObject();
        names.addProperty(language, title);
        return names;
    }

    static void writeSlotGeometry(JsonObject slot, Rectangle source) {
        writeSlotGeometry(slot, source, source);
    }

    private static void writeSlotGeometry(JsonObject slot, Rectangle bounds, Rectangle visual) {
        slot.add("rect", rect(bounds.x, bounds.y, bounds.width, bounds.height));
        slot.add("visual_rect", rect(visual.x, visual.y, visual.width, visual.height));
    }

    private static JsonObject rect(int x, int y, int width, int height) {
        JsonObject rect = new JsonObject();
        rect.addProperty("x", x);
        rect.addProperty("y", y);
        rect.addProperty("width", width);
        rect.addProperty("height", height);
        return rect;
    }

    private static Path templateCollectionPath(ExportContext context, ResourceLocation categoryId) {
        return ExportPaths.idFile(context.root(), "recipes/jei/templates", null, categoryId, ".json");
    }

    private static Path recipeCollectionPath(ExportContext context, ResourceLocation categoryId) {
        return ExportPaths.idFile(context.root(), "recipes/jei/recipes", null, categoryId, ".json");
    }

    private static Path templateBackgroundPath(
        ExportContext context,
        ResourceLocation categoryId,
        String templateId
    ) {
        Path namespaceRoot = ExportPaths.namespaceRoot(context.root().resolve("recipes/jei/backgrounds"), categoryId);
        Path categoryRoot = ExportPaths.safeResolve(namespaceRoot, categoryId.getPath());
        return ExportPaths.safeResolve(categoryRoot, templateId + ".png");
    }

    private static String relative(ExportContext context, Path path) {
        return context.root().relativize(path).toString().replace('\\', '/');
    }

    private static String recipeKey(Entry entry) {
        return entry.recipeId + "#" + recipeOrdinal(entry.index);
    }

    private static String recipeIndexKey(Entry entry) {
        return entry.type + "|" + recipeKey(entry);
    }

    void writeOutputs(ExportContext context) {
        if (outputsWritten) {
            return;
        }
        outputsWritten = true;
        Map<String, Entry> categories = new HashMap<>();
        for (Entry entry : entries) {
            categories.putIfAbsent(entry.type.toString(), entry);
        }
        List<String> categoryIds = new ArrayList<>(categories.keySet());
        categoryIds.sort(String::compareTo);
        for (String categoryId : categoryIds) {
            Entry representative = categories.get(categoryId);
            if (representative == null) {
                continue;
            }

            LinkedHashMap<String, JsonObject> templates = templatesByCategory.getOrDefault(
                categoryId,
                new LinkedHashMap<>()
            );
            JsonArray templateArray = new JsonArray();
            templates.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> templateArray.add(entry.getValue()));
            JsonArray recipes = recipesByCategory.getOrDefault(categoryId, new JsonArray());
            boolean templatesOnly = context.config().exportsRecipeTypeTemplatesOnly(categoryId);

            int contentWidth = representative.category.width;
            int contentHeight = representative.category.height;
            int canvasWidth = contentWidth;
            int canvasHeight = contentHeight;

            JsonObject templateRoot = new JsonObject();
            templateRoot.addProperty("schema_version", "mcmods-jei-template-collection/v2");
            templateRoot.addProperty("recipe_type_id", categoryId);
            templateRoot.addProperty("export_mode", templatesOnly ? "templates_only" : "full");
            templateRoot.addProperty("recipes_omitted", templatesOnly);
            templateRoot.addProperty("coordinate_space", "logical_pixels");
            templateRoot.addProperty("image_scale", IMAGE_SCALE);
            templateRoot.add("canvas", rect(0, 0, canvasWidth, canvasHeight));
            templateRoot.add("image_pixels", rect(0, 0, canvasWidth * IMAGE_SCALE, canvasHeight * IMAGE_SCALE));
            templateRoot.add("content", rect(0, 0, contentWidth, contentHeight));
            templateRoot.addProperty("template_count", templateArray.size());
            templateRoot.add("templates", templateArray);

            JsonObject recipeRoot = new JsonObject();
            recipeRoot.addProperty("schema_version", "mcmods-jei-recipe-collection/v2");
            recipeRoot.addProperty("recipe_type_id", categoryId);
            recipeRoot.addProperty("export_mode", templatesOnly ? "templates_only" : "full");
            recipeRoot.addProperty("recipes_omitted", templatesOnly);
            recipeRoot.addProperty(
                "template_collection",
                relative(context, templateCollectionPath(context, representative.type))
            );
            recipeRoot.addProperty("count", recipes.size());
            recipeRoot.add("recipes", recipes);

            JsonObject categoryMetadata = categoryMetadataById.get(categoryId);
            if (categoryMetadata != null) {
                categoryMetadata.addProperty("template_count", templateArray.size());
                categoryMetadata.addProperty("background_count", templateArray.size());
                // Preserve indexed recipes whose layout could not be drawn.
                categoryMetadata.addProperty("exported_recipe_count", categoryMetadata.get("recipe_count").getAsInt());
            }

            try {
                context.writeJson(
                    relative(context, templateCollectionPath(context, representative.type)),
                    templateRoot
                );
                context.report().addCount(ID, "template_collection_files", 1);
            } catch (Exception exception) {
                context.report().error(ID, categoryId + ":template_collection", exception);
            }
            try {
                context.writeJson(
                    relative(context, recipeCollectionPath(context, representative.type)),
                    recipeRoot
                );
                context.report().addCount(ID, "recipe_collection_files", 1);
            } catch (Exception exception) {
                context.report().error(ID, categoryId + ":recipe_collection", exception);
            }
        }

        JsonObject indexJson = new JsonObject();
        indexJson.addProperty("schema_version", "mcmods-jei-categories/v7");
        indexJson.addProperty("category_count", categoryIndex.size());
        indexJson.addProperty("recipe_count", recipeIndex.size());
        // The importer joins this count to indexed layouts, not template-only samples.
        indexJson.addProperty("layout_sample_count", JeiLayoutTemplateJson.layoutCount(recipeIndex));
        indexJson.add("filter_summary", filterSummary);
        indexJson.add("categories", categoryIndex);
        indexJson.add("recipes", recipeIndex);
        try {
            context.writeJson("recipes/jei/categories.json", indexJson);
        } catch (Exception exception) {
            context.report().error(ID, "categories_index", exception);
        }
    }

    private static JsonArray stringArray(Iterable<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    static RecipeId recipeId(ExportContext context, Category category, Object recipe, int index) {
        try {
            IRecipe inner = unwrap(recipe);
            if (inner != null && inner.getRegistryName() != null) {
                return new RecipeId(inner.getRegistryName(), "minecraft_recipe", true);
            }
            if (recipe instanceof ICraftingRecipeWrapper) {
                ResourceLocation id = ((ICraftingRecipeWrapper) recipe).getRegistryName();
                if (id != null) return new RecipeId(id, "jei_category", true);
            }
        } catch (Throwable failure) {
            context.report().error(ID, category.type + ":minecraft_recipe_id", failure);
        }
        return new RecipeId(generatedRecipeId(category.type, index), "generated_index", false);
    }

    static final class RecipeId {
        private final ResourceLocation value;
        private final String source;
        private final boolean canonical;

        RecipeId(ResourceLocation value, String source, boolean canonical) {
            this.value = value;
            this.source = source;
            this.canonical = canonical;
        }

        public ResourceLocation value() { return value; }
        public String source() { return source; }
        public boolean canonical() { return canonical; }
    }

    static IRecipe unwrap(Object wrapper) {
        if (wrapper instanceof IRecipe) return (IRecipe) wrapper;
        for (String getter : new String[]{"getRecipe", "getWrappedRecipe"}) {
            try {
                java.lang.reflect.Method accessor = wrapper.getClass().getMethod(getter);
                if (!IRecipe.class.isAssignableFrom(accessor.getReturnType()) || Modifier.isStatic(accessor.getModifiers())) continue;
                accessor.setAccessible(true);
                IRecipe inner = (IRecipe) accessor.invoke(wrapper);
                if (inner != null) return inner;
            } catch (ReflectiveOperationException | SecurityException failure) { ExportReport.rethrowFatal(failure); }
        }
        IRecipe match = null;
        for (Class<?> c = wrapper.getClass(); c != null; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || !IRecipe.class.isAssignableFrom(f.getType())) continue;
                try {
                    f.setAccessible(true);
                    IRecipe candidate = (IRecipe) f.get(wrapper);
                    if (candidate != null) {
                        if (match != null && match != candidate) return null;
                        match = candidate;
                    }
                } catch (ReflectiveOperationException | SecurityException ignored) {
                    // The public ICraftingRecipeWrapper contract remains available.
                }
            }
        }
        return match;
    }

    private static String underlyingRecipeTypeId(Object recipe) {
        return unwrap(recipe) != null || recipe instanceof ICraftingRecipeWrapper ? "minecraft:crafting" : null;
    }

    static ResourceLocation categoryId(String uid, String modName) {
        String normalized = uid.trim().toLowerCase(Locale.ROOT);
        int split = normalized.indexOf(':');
        if (split < 0) split = normalized.indexOf('.');
        String namespace = split > 0 ? normalized.substring(0, split) : "";
        String path = split > 0 ? normalized.substring(split + 1) : normalized;
        if (namespace.isEmpty()) {
            for (net.minecraftforge.fml.common.ModContainer mod :
                    net.minecraftforge.fml.common.Loader.instance().getIndexedModList().values()) {
                if (mod.getName().equalsIgnoreCase(modName) || mod.getModId().equalsIgnoreCase(modName)) {
                    namespace = mod.getModId();
                    break;
                }
            }
        }
        if (!namespace.matches("[a-z0-9_-][a-z0-9_.-]*")) namespace = "jei";
        path = ClassicStacks.path(path);
        return new ResourceLocation(namespace, path);
    }

    static ResourceLocation generatedRecipeId(ResourceLocation categoryId, int index) {
        return new ResourceLocation(
            categoryId.getNamespace(),
            categoryId.getPath() + "/__generated/recipe_" + recipeOrdinal(index)
        );
    }

    private static String recipeOrdinal(int index) {
        return String.format(Locale.ROOT, "%06d", index);
    }

    private static void addRecipeIdentity(JsonObject target, Entry entry) {
        target.addProperty("recipe_id", entry.recipeId.toString());
        target.addProperty("recipe_id_source", entry.recipeIdSource);
        target.addProperty("recipe_id_canonical", entry.canonicalRecipeId);
        target.addProperty("origin_kind", entry.canonicalRecipeId ? "registered_recipe" : "jei_generated_recipe");
        if (entry.underlyingRecipeTypeId != null) {
            target.addProperty("underlying_recipe_type_id", entry.underlyingRecipeTypeId);
        }
        RecipeSourceMetadata.add(
            target,
            entry.canonicalRecipeId ? entry.recipeId : entry.type,
            entry.canonicalRecipeId ? "recipe_id_namespace" : "recipe_type_namespace"
        );
    }

    private static JsonObject filterSummary(
        int discovered,
        int exported,
        int layoutSamples,
        Map<String, Integer> excludedByReason,
        Map<String, Map<String, Integer>> excludedByCategory
    ) {
        JsonObject summary = new JsonObject();
        summary.addProperty("policy", "source_recipe_namespace_with_recipe_id_deduplication");
        summary.addProperty("discovered_recipe_presentations", discovered);
        summary.addProperty("exported_recipe_presentations", exported);
        summary.addProperty("layout_sample_presentations", layoutSamples);
        summary.addProperty("excluded_recipe_presentations", discovered - layoutSamples);
        JsonObject reasons = new JsonObject();
        excludedByReason.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .forEach(entry -> reasons.addProperty(entry.getKey(), entry.getValue()));
        summary.add("excluded_by_reason", reasons);
        JsonObject categories = new JsonObject();
        excludedByCategory.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .forEach(category -> {
                JsonObject counts = new JsonObject();
                category.getValue().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(reason -> counts.addProperty(reason.getKey(), reason.getValue()));
                categories.add(category.getKey(), counts);
            });
        summary.add("excluded_by_recipe_type", categories);
        return summary;
    }

    private static void mergeTemplateSemantics(JsonArray targetSlots, JsonArray incomingSlots) {
        Map<String, JsonObject> targetById = new HashMap<>();
        targetSlots.forEach(element -> {
            JsonObject slot = element.getAsJsonObject();
            targetById.put(slot.get("slot_id").getAsString(), slot);
        });
        incomingSlots.forEach(element -> {
            JsonObject incoming = element.getAsJsonObject();
            JsonObject target = targetById.get(incoming.get("slot_id").getAsString());
            if (target != null
                && "byproduct".equals(incoming.get("role").getAsString())
                && !"byproduct".equals(target.get("role").getAsString())) {
                target.addProperty("role", "byproduct");
            }
        });
    }

    @Override
    public String progress() {
        return index + "/" + entries.size();
    }

    @SuppressWarnings("rawtypes")
    static final class Category {
        private final ResourceLocation type;
        private final IRecipeCategory value;
        private final IDrawable background;
        private final int width;
        private final int height;

        Category(ResourceLocation type, IRecipeCategory value, IDrawable background, int width, int height) {
            this.type = type;
            this.value = value;
            this.background = background;
            this.width = width;
            this.height = height;
        }

        public ResourceLocation type() { return type; }
        public IRecipeCategory value() { return value; }
        public IDrawable background() { return background; }
        public int width() { return width; }
        public int height() { return height; }
    }

    private static final class Entry {
        private final int ordinal;
        private final ResourceLocation type;
        private final Category category;
        private final IRecipeWrapper recipe;
        private final int index;
        private final ResourceLocation recipeId;
        private final String recipeIdSource;
        private final boolean canonicalRecipeId;
        private final String underlyingRecipeTypeId;

        private Entry(int ordinal, ResourceLocation type, Category category, IRecipeWrapper recipe, int index,
                      ResourceLocation recipeId, String recipeIdSource, boolean canonicalRecipeId,
                      String underlyingRecipeTypeId) {
            this.ordinal = ordinal;
            this.type = type;
            this.category = category;
            this.recipe = recipe;
            this.index = index;
            this.recipeId = recipeId;
            this.recipeIdSource = recipeIdSource;
            this.canonicalRecipeId = canonicalRecipeId;
            this.underlyingRecipeTypeId = underlyingRecipeTypeId;
        }
    }
}
