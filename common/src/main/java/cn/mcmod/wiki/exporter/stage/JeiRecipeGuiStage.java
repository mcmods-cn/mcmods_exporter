package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import cn.mcmod.wiki.exporter.util.ProbabilityText;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Exports one ingredient-free GUI background per layout template together with
 * one deduplicated slot-template collection per JEI RecipeType. Recipe files
 * only bind ingredients to stable slot IDs; the website resolves coordinates
 * through the referenced template and draws separately exported icons.
 */
public final class JeiRecipeGuiStage implements ExportStage {
    public static final String ID = "jei_recipe_gui";
    private static final int PADDING = 4;
    private static final int IMAGE_SCALE = 4;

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
        List<Entry> discovered = discover(context, runtime.getRecipeManager());

        List<JeiRecipeSelection.Candidate> candidates = discovered.stream()
            .filter(entry -> !context.config().excludesRecipeType(entry.type.getUid().toString()))
            .map(entry -> new JeiRecipeSelection.Candidate(
                entry.ordinal,
                entry.type.getUid().toString(),
                entry.recipeId.toString(),
                entry.canonicalRecipeId,
                entry.underlyingRecipeTypeId
            ))
            .toList();
        JeiRecipeSelection.Result selection = JeiRecipeSelection.select(candidates, context.config().namespaces());
        Map<String, Integer> excludedByReason = new HashMap<>();
        Map<String, Map<String, Integer>> excludedByCategory = new HashMap<>();
        Map<String, Integer> categoryCounts = new HashMap<>();
        Map<String, Entry> categoryRepresentatives = new HashMap<>();
        int templateOnlyPresentationCount = 0;
        for (Entry exportEntry : discovered) {
            String categoryId = exportEntry.type.getUid().toString();
            String exclusion = context.config().excludesRecipeType(categoryId)
                ? "configured_recipe_type_exclusion"
                : selection.exclusions().get(exportEntry.ordinal);
            if (exclusion != null) {
                excludedByReason.merge(exclusion, 1, Integer::sum);
                excludedByCategory.computeIfAbsent(
                    exportEntry.type.getUid().toString(),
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
                relative(context, templateCollectionPath(context, exportEntry.type.getUid()))
            );
            recipeJson.addProperty(
                "recipe_collection",
                relative(context, recipeCollectionPath(context, exportEntry.type.getUid()))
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
            RecipeType<?> type = representative.type;
            Category category = representative.category;
            templatesByCategory.putIfAbsent(categoryId, new LinkedHashMap<>());
            recipesByCategory.putIfAbsent(categoryId, new JsonArray());
            JsonObject categoryJson = new JsonObject();
            categoryJson.addProperty("recipe_type_id", categoryId);
            try {
                addLocalizedComponent(context, categoryJson, "title", category.value.getTitle());
            } catch (Throwable failure) {
                context.report().error(ID, categoryId + ":title", failure);
                addLocalizedComponent(context, categoryJson, "title", new TextComponent(categoryId));
            }
            categoryJson.addProperty("width", category.width);
            categoryJson.addProperty("height", category.height);
            boolean templatesOnly = context.config().exportsRecipeTypeTemplatesOnly(categoryId);
            categoryJson.addProperty("export_mode", templatesOnly ? "templates_only" : "full");
            categoryJson.addProperty("recipes_omitted", templatesOnly);
            categoryJson.addProperty("source_recipe_count", categoryCounts.get(categoryId));
            categoryJson.addProperty("recipe_count", templatesOnly ? 0 : categoryCounts.get(categoryId));
            categoryJson.addProperty("template_collection", relative(context, templateCollectionPath(context, type.getUid())));
            categoryJson.addProperty("recipe_collection", relative(context, recipeCollectionPath(context, type.getUid())));
            categoryJson.addProperty("image_scale", IMAGE_SCALE);
            categoryJson.add("canvas", rect(0, 0, category.width + PADDING * 2, category.height + PADDING * 2));
            JsonArray catalysts = serializeRecipeCatalysts(context, type);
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

    private static List<Entry> discover(ExportContext context, IRecipeManager manager) {
        List<Category> categories = new ArrayList<>();
        try {
            manager.createRecipeCategoryLookup().includeHidden().get().forEach(category -> {
                try {
                    var type = category.getRecipeType();
                    // Resolve IDs and paths inside the per-category boundary, before sorting.
                    templateCollectionPath(context, type.getUid());
                    recipeCollectionPath(context, type.getUid());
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
        categories.sort(Comparator.comparing(category -> category.type.getUid().toString()));
        List<Entry> discovered = new ArrayList<>();
        for (Category category : categories) {
            RecipeType<?> type = category.type;
            try {
                var recipes = manager.createRecipeLookup(type).includeHidden().get().iterator();
                int index = 0;
                while (recipes.hasNext()) {
                    Object recipe = recipes.next();
                    int localIndex = index++;
                    try {
                        RecipeId id = recipeId(context, category, recipe, localIndex);
                        String underlyingType = null;
                        try {
                            underlyingType = underlyingRecipeTypeId(recipe);
                        } catch (Throwable failure) {
                            context.report().error(ID, type.getUid() + ":underlying_type", failure);
                        }
                        discovered.add(new Entry(discovered.size(), type, category, recipe, localIndex,
                            id.value, id.source, id.canonical, underlyingType));
                    } catch (Throwable failure) {
                        context.report().error(ID, type.getUid() + "#" + localIndex, failure);
                    }
                }
            } catch (Throwable failure) {
                context.report().error(ID, type.getUid() + ":lookup", failure);
            }
        }
        return discovered;
    }

    private static void writeLayout(ExportContext context, JsonObject json, Entry entry) {
        try {
            RecipeLayoutNormalizer.write(json, entry.recipe);
        } catch (Throwable failure) {
            context.report().error(ID, entry.type.getUid() + ":layout_kind", failure);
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
            boolean includeRecipeBindings = !context.config().exportsRecipeTypeTemplatesOnly(entry.type.getUid().toString());
            renderEntry(context, entry, includeRecipeBindings);
            context.report().addCount(
                ID,
                includeRecipeBindings ? "recipe_bindings" : "template_only_layout_samples",
                1
            );
        } catch (Throwable throwable) {
            context.report().error(ID, entry.type.getUid() + "#" + entry.index, throwable);
        }
        if (index >= entries.size()) {
            writeOutputs(context);
            return StageResult.DONE;
        }
        return StageResult.MORE_WORK;
    }

    @SuppressWarnings({"rawtypes", "unchecked", "removal"})
    private void renderEntry(ExportContext context, Entry entry, boolean includeRecipeBindings) throws Exception {
        JeiLayoutCapture layout = new JeiLayoutCapture(runtime, JeiPlatform.instance,
            failure -> context.report().error(ID, recipeKey(entry) + ":slot", failure));
        layout.capture(entry.category.value, entry.recipe, JeiLayoutCapture.EMPTY_FOCUS);

        int contentWidth = entry.category.width;
        int contentHeight = entry.category.height;
        int canvasWidth = contentWidth + PADDING * 2;
        int canvasHeight = contentHeight + PADDING * 2;
        JsonArray serializedSlots = serializeSlots(context, layout, runtime.getIngredientManager());
        List<ProbabilityText.Draw> drawnProbabilities;
        try {
            drawnProbabilities = OffscreenRenderer.renderJei(
                canvasWidth, canvasHeight, 1, null,
                pose -> layout.draw(entry.category.value, entry.recipe, entry.category.background, pose, PADDING)
            );
        } catch (Throwable throwable) {
            drawnProbabilities = List.of();
            context.report().error(ID, recipeKey(entry) + ":jei_probability_capture", throwable);
        }
        JeiSlotSemantics.enrich(serializedSlots, drawnProbabilities);
        JeiLayoutTemplateJson.prepareForImport(serializedSlots, canvasWidth, canvasHeight);
        JeiLayoutTemplateJson.Split split = JeiLayoutTemplateJson.split(serializedSlots);
        renderTemplateBackground(context, entry, layout, split.templateId(), canvasWidth, canvasHeight);

        String categoryId = entry.type.getUid().toString();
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
                relative(context, templateBackgroundPath(context, entry.type.getUid(), split.templateId()))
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
        recipeBindings.addProperty("render_locale", context.minecraft().getLanguageManager().getSelected().getCode());
        JsonObject parameters = RecipeParameterExtractor.extract(entry.recipe);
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
                relative(context, templateBackgroundPath(context, entry.type.getUid(), split.templateId()))
            );
            indexEntry.addProperty("layout_available", true);
            indexEntry.addProperty("background_available", true);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void renderTemplateBackground(
        ExportContext context,
        Entry entry,
        JeiLayoutCapture layout,
        String templateId,
        int canvasWidth,
        int canvasHeight
    ) throws Exception {
        String templateKey = entry.type.getUid() + "|" + templateId;
        if (renderedTemplates.contains(templateKey)) {
            return;
        }
        OffscreenRenderer.renderJei(
            canvasWidth, canvasHeight, IMAGE_SCALE,
            templateBackgroundPath(context, entry.type.getUid(), templateId),
            pose -> layout.draw(entry.category.value, entry.recipe, entry.category.background, pose, PADDING)
        );
        renderedTemplates.add(templateKey);
        context.report().addCount(ID, "template_backgrounds", 1);
    }

    static JsonArray serializeSlots(ExportContext context, JeiLayoutCapture layout, IIngredientManager manager) {
        JsonArray slots = new JsonArray();
        for (JeiLayoutCapture.Slot captured : layout.slots()) {
            IRecipeSlotView slot = captured.view();
            JsonObject json = new JsonObject();
            json.addProperty("index", slots.size());
            String jeiRole = slot.getRole().name().toLowerCase(Locale.ROOT);
            json.addProperty("role", jeiRole);
            json.addProperty("jei_role", jeiRole);
            slot.getSlotName().ifPresent(name -> json.addProperty("name", name));
            writeSlotGeometry(json, captured.rect(), captured.visualRect());

            JsonArray alternatives = new JsonArray();
            slot.getAllIngredients().forEach(ingredient -> {
                try {
                    alternatives.add(serializeTypedIngredient(manager, ingredient));
                } catch (Throwable failure) {
                    context.report().error(ID, "slot_" + slots.size() + ":alternative", failure);
                }
            });
            json.addProperty("clickable", alternatives.size() > 0);
            json.add("alternatives", alternatives);

            try {
                List<ItemStack> items = slot.getIngredients(VanillaTypes.ITEM_STACK).toList();
                if (!items.isEmpty()) {
                    manager.getIngredientHelper(VanillaTypes.ITEM_STACK)
                        .getTagEquivalent(items)
                        .ifPresent(tag -> json.addProperty("item_tag_equivalent", tag.toString()));
                }
            } catch (Throwable failure) {
                context.report().error(ID, "slot_" + slots.size() + ":tag", failure);
            }
            JsonArray tooltip = new JsonArray();
            try {
                for (Component component : captured.tooltip(slot)) {
                    JsonObject line = new JsonObject();
                    line.addProperty("text", component.getString());
                    line.add("texts", context.componentNames(component));
                    if (component instanceof TranslatableComponent translatable) {
                        line.addProperty("translation_key", translatable.getKey());
                    }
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

    private JsonArray serializeRecipeCatalysts(ExportContext context, RecipeType<?> type) {
        List<JsonObject> catalysts = new ArrayList<>();
        try {
            runtime.getRecipeManager()
                .createRecipeCatalystLookup(type)
                .includeHidden()
                .get()
                .forEach(ingredient -> {
                    try {
                        catalysts.add(serializeTypedIngredient(runtime.getIngredientManager(), ingredient));
                    } catch (Throwable throwable) {
                        context.report().error(
                            ID,
                            type.getUid() + ":catalyst",
                            throwable
                        );
                    }
                });
        } catch (Throwable throwable) {
            context.report().error(ID, type.getUid() + ":catalysts", throwable);
        }
        return JeiIngredientJson.stableUnique(catalysts);
    }

    private static <T> JsonObject serializeTypedIngredient(IIngredientManager manager, ITypedIngredient<T> typedIngredient) {
        JsonObject json = new JsonObject();
        T ingredient = typedIngredient.getIngredient();
        IIngredientHelper<T> helper = manager.getIngredientHelper(typedIngredient.getType());
        json.addProperty("type", JeiIngredientCompat.uid(typedIngredient.getType()));
        try {
            json.addProperty("resource_location", helper.getResourceLocation(ingredient).toString());
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
            json.addProperty("resource_location_unavailable", true);
        }
        try {
            json.addProperty("unique_id", helper.getUniqueId(ingredient, UidContext.Recipe));
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
            json.addProperty("unique_id_unavailable", true);
        }
        JeiIngredientCompat.writeStackData(json, ingredient);

        typedIngredient.getIngredient(VanillaTypes.ITEM_STACK).ifPresent(stack -> {
            JsonObject stackJson = ExportContext.stackJson(stack);
            stackJson.entrySet().forEach(entry -> json.add(entry.getKey(), entry.getValue()));
        });
        return json;
    }

    private static void addLocalizedComponent(ExportContext context, JsonObject target, String field, Component component) {
        target.addProperty(field + "_component", Component.Serializer.toJson(component));
        target.add(field + "_names", context.componentNames(component));
        if (component instanceof TranslatableComponent translatable) {
            target.addProperty(field + "_translation_key", translatable.getKey());
        }
    }

    static void writeSlotGeometry(JsonObject slot, Rect2i source) {
        writeSlotGeometry(slot, source, source);
    }

    private static void writeSlotGeometry(JsonObject slot, Rect2i bounds, Rect2i visual) {
        slot.add("rect", rect(PADDING + bounds.getX(), PADDING + bounds.getY(), bounds.getWidth(), bounds.getHeight()));
        slot.add("visual_rect", rect(PADDING + visual.getX(), PADDING + visual.getY(), visual.getWidth(), visual.getHeight()));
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
        Path namespaceRoot = context.root().resolve("recipes/jei/backgrounds").resolve(categoryId.getNamespace());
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
        return entry.type.getUid() + "|" + recipeKey(entry);
    }

    private void writeOutputs(ExportContext context) {
        if (outputsWritten) {
            return;
        }
        outputsWritten = true;
        Map<String, Entry> categories = new HashMap<>();
        for (Entry entry : entries) {
            categories.putIfAbsent(entry.type.getUid().toString(), entry);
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
            int canvasWidth = contentWidth + PADDING * 2;
            int canvasHeight = contentHeight + PADDING * 2;

            JsonObject templateRoot = new JsonObject();
            templateRoot.addProperty("schema_version", "mcmods-jei-template-collection/v2");
            templateRoot.addProperty("recipe_type_id", categoryId);
            templateRoot.addProperty("export_mode", templatesOnly ? "templates_only" : "full");
            templateRoot.addProperty("recipes_omitted", templatesOnly);
            templateRoot.addProperty("coordinate_space", "logical_pixels");
            templateRoot.addProperty("image_scale", IMAGE_SCALE);
            templateRoot.add("canvas", rect(0, 0, canvasWidth, canvasHeight));
            templateRoot.add("image_pixels", rect(0, 0, canvasWidth * IMAGE_SCALE, canvasHeight * IMAGE_SCALE));
            templateRoot.add("content", rect(PADDING, PADDING, contentWidth, contentHeight));
            templateRoot.addProperty("template_count", templateArray.size());
            templateRoot.add("templates", templateArray);

            JsonObject recipeRoot = new JsonObject();
            recipeRoot.addProperty("schema_version", "mcmods-jei-recipe-collection/v2");
            recipeRoot.addProperty("recipe_type_id", categoryId);
            recipeRoot.addProperty("export_mode", templatesOnly ? "templates_only" : "full");
            recipeRoot.addProperty("recipes_omitted", templatesOnly);
            recipeRoot.addProperty(
                "template_collection",
                relative(context, templateCollectionPath(context, representative.type.getUid()))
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
                    relative(context, templateCollectionPath(context, representative.type.getUid())),
                    templateRoot
                );
                context.report().addCount(ID, "template_collection_files", 1);
            } catch (Exception exception) {
                context.report().error(ID, categoryId + ":template_collection", exception);
            }
            try {
                context.writeJson(
                    relative(context, recipeCollectionPath(context, representative.type.getUid())),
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

    @SuppressWarnings("unchecked")
    static RecipeId recipeId(ExportContext context, Category category, Object recipe, int index) {
        if (recipe instanceof Recipe<?> vanilla) {
            try {
                ResourceLocation id = vanilla.getId();
                if (id != null) return new RecipeId(id, "minecraft_recipe", true);
            } catch (Throwable failure) {
                context.report().error(ID, category.type.getUid() + ":minecraft_recipe_id", failure);
            }
        }
        try {
            ResourceLocation id = category.value.getRegistryName(recipe);
            if (id != null) return new RecipeId(id, "jei_category", true);
        } catch (Throwable failure) {
            context.report().error(ID, category.type.getUid() + ":recipe_id", failure);
        }
        return new RecipeId(generatedRecipeId(category.type, index), "generated_index", false);
    }

    record RecipeId(ResourceLocation value, String source, boolean canonical) {}

    private static String underlyingRecipeTypeId(Object recipe) {
        if (!(recipe instanceof Recipe<?> minecraftRecipe)) {
            return null;
        }
        ResourceLocation type = Registry.RECIPE_TYPE.getKey(minecraftRecipe.getType());
        return type == null ? null : type.toString();
    }

    static ResourceLocation generatedRecipeId(RecipeType<?> type, int index) {
        ResourceLocation categoryId = type.getUid();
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
            entry.canonicalRecipeId ? entry.recipeId : entry.type.getUid(),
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
    record Category(RecipeType<?> type, IRecipeCategory value, IDrawable background, int width, int height) {}

    private record Entry(
        int ordinal,
        RecipeType<?> type,
        Category category,
        Object recipe,
        int index,
        ResourceLocation recipeId,
        String recipeIdSource,
        boolean canonicalRecipeId,
        String underlyingRecipeTypeId
    ) {
    }
}
