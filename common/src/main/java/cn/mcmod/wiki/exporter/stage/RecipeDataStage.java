package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.OnceStage;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class RecipeDataStage extends OnceStage {
    public static final String ID = "recipes";

    @Override
    public String id() {
        return ID;
    }

    @Override
    protected void run(ExportContext context) throws Exception {
        List<Recipe<?>> recipes = new ArrayList<>(context.minecraft().level.getRecipeManager().getRecipes());
        recipes.sort(Comparator.comparing(recipe -> recipe.getId().toString()));
        JsonArray data = new JsonArray();
        int selectedRecipeCount = 0;
        int excludedRecipeTypeCount = 0;
        int templateOnlyRecipeTypeCount = 0;
        for (Recipe<?> recipe : recipes) {
            if (!context.matches(recipe.getId())) {
                continue;
            }
            selectedRecipeCount++;
            String recipeTypeId = recipeTypeId(recipe);
            if (context.config().excludesRecipeType(recipeTypeId)) {
                excludedRecipeTypeCount++;
                continue;
            }
            if (context.config().exportsRecipeTypeTemplatesOnly(recipeTypeId)) {
                templateOnlyRecipeTypeCount++;
                continue;
            }
            try {
                data.add(recipeJson(context, recipe));
            } catch (Throwable throwable) {
                context.report().error(ID, recipe.getId(), throwable);
            }
        }
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-recipes/v2");
        root.addProperty("selected_recipe_count", selectedRecipeCount);
        root.addProperty("count", data.size());
        root.addProperty("excluded_recipe_type_count", excludedRecipeTypeCount);
        root.addProperty("template_only_recipe_type_count", templateOnlyRecipeTypeCount);
        root.add("recipes", data);
        context.writeJson("recipes/recipes.json", root);
        // The importer requires an index even when this loader has no recipe viewer.
        // Do not substitute it for a failed capture or a deliberately disabled module.
        if (context.config().moduleEnabled("jei") && context.config().profile().includesImages()
            && !cn.mcmod.wiki.exporter.task.ExportPipeline.hasJei()) {
            context.writeJson("recipes/jei/categories.json", emptyViewerIndex(
                context.config().excludedRecipeTypes(), context.config().templateOnlyRecipeTypes()));
        }
        context.report().addCount(ID, "recipes", data.size());
        context.report().addCount(ID, "excluded_recipe_types", excludedRecipeTypeCount);
        context.report().addCount(ID, "template_only_recipes_omitted", templateOnlyRecipeTypeCount);
    }

    private static JsonObject recipeJson(ExportContext context, Recipe<?> recipe) {
        JsonObject json = new JsonObject();
        json.addProperty("id", recipe.getId().toString());
        RecipeSourceMetadata.add(json, recipe.getId(), "recipe_id_namespace");
        ResourceLocation type = Registry.RECIPE_TYPE.getKey(recipe.getType());
        ResourceLocation serializer = Registry.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
        json.addProperty("type", type == null ? recipe.getType().toString() : type.toString());
        if (serializer != null) {
            json.addProperty("serializer", serializer.toString());
        }
        RecipeLayoutNormalizer.write(json, recipe);
        json.addProperty("group", recipe.getGroup());
        json.addProperty("special", recipe.isSpecial());
        json.addProperty("incomplete", recipe.getIngredients().isEmpty() || recipe.getIngredients().stream().anyMatch(value -> !value.isEmpty() && value.getItems().length == 0));

        JsonArray ingredients = new JsonArray();
        for (Ingredient ingredient : recipe.getIngredients()) {
            JsonObject ingredientJson = new JsonObject();
            JsonArray alternatives = new JsonArray();
            for (ItemStack stack : ingredient.getItems()) {
                alternatives.add(ExportContext.stackJson(stack));
            }
            ingredientJson.add("alternatives", alternatives);
            ingredientJson.addProperty("alternative_count", alternatives.size());
            ingredients.add(ingredientJson);
        }
        json.add("ingredients", ingredients);
        json.add("result", ExportContext.stackJson(recipe.getResultItem()));

        if (recipe instanceof ShapedRecipe) {
            ShapedRecipe shaped = (ShapedRecipe) recipe;
            json.addProperty("width", shaped.getWidth());
            json.addProperty("height", shaped.getHeight());
        }
        if (recipe instanceof AbstractCookingRecipe) {
            AbstractCookingRecipe cooking = (AbstractCookingRecipe) recipe;
            json.addProperty("cooking_time_ticks", cooking.getCookingTime());
            json.addProperty("experience", cooking.getExperience());
        }
        JsonObject parameters = RecipeParameterExtractor.extract(recipe);
        json.addProperty("parameter_count", parameters.size());
        json.add("parameters", parameters);
        RecipeLayoutNormalizer.finishBaseRecipe(json);
        return json;
    }

    private static String recipeTypeId(Recipe<?> recipe) {
        ResourceLocation type = Registry.RECIPE_TYPE.getKey(recipe.getType());
        return type == null ? recipe.getType().toString() : type.toString();
    }

    static JsonObject emptyViewerIndex(Iterable<String> excluded, Iterable<String> templatesOnly) {
        JsonObject summary = new JsonObject();
        summary.addProperty("policy", "source_recipe_namespace_with_recipe_id_deduplication");
        summary.addProperty("discovered_recipe_presentations", 0);
        summary.addProperty("exported_recipe_presentations", 0);
        summary.addProperty("excluded_recipe_presentations", 0);
        summary.addProperty("layout_sample_presentations", 0);
        summary.addProperty("template_only_recipe_presentations", 0);
        summary.add("excluded_by_reason", new JsonObject());
        summary.add("excluded_by_recipe_type", new JsonObject());
        JsonArray excludes = new JsonArray();
        excluded.forEach(excludes::add);
        JsonArray templates = new JsonArray();
        templatesOnly.forEach(templates::add);
        summary.add("configured_excluded_recipe_type_ids", excludes);
        summary.add("configured_template_only_recipe_type_ids", templates);
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-jei-categories/v7");
        index.addProperty("category_count", 0);
        index.addProperty("recipe_count", 0);
        index.addProperty("layout_sample_count", 0);
        index.add("filter_summary", summary);
        index.add("categories", new JsonArray());
        index.add("recipes", new JsonArray());
        return index;
    }
}
