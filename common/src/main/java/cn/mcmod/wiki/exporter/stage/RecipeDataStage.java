package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.OnceStage;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraft.util.ResourceLocation;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.FurnaceRecipes;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.common.crafting.IShapedRecipe;
import java.util.Map;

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
        List<IRecipe> recipes = new ArrayList<>(ForgeRegistries.RECIPES.getValuesCollection());
        recipes.sort(Comparator.comparing(recipe -> recipe.getRegistryName().toString()));
        JsonArray data = new JsonArray();
        int selectedRecipeCount = 0;
        int excludedRecipeTypeCount = 0;
        int templateOnlyRecipeTypeCount = 0;
        for (IRecipe recipe : recipes) {
            if (!context.matches(recipe.getRegistryName())) {
                continue;
            }
            selectedRecipeCount++;
            String recipeTypeId = "minecraft:crafting";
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
                context.report().error(ID, recipe.getRegistryName(), throwable);
            }
        }
        FurnaceRecipes furnace = FurnaceRecipes.instance();
        List<Map.Entry<ItemStack, ItemStack>> smelts = new ArrayList<>(furnace.getSmeltingList().entrySet());
        smelts.sort(Comparator.comparing(e -> e.getKey().serializeNBT().toString() + e.getValue().serializeNBT()));
        for (Map.Entry<ItemStack, ItemStack> entry : smelts) {
            ItemStack output = entry.getValue();
            if (output.isEmpty() || !context.matches(output.getItem().getRegistryName())) continue;
            selectedRecipeCount++;
            String type = "minecraft:smelting";
            if (context.config().excludesRecipeType(type)) { excludedRecipeTypeCount++; continue; }
            if (context.config().exportsRecipeTypeTemplatesOnly(type)) { templateOnlyRecipeTypeCount++; continue; }
            try {
                JsonObject row = new JsonObject();
                ResourceLocation id = new ResourceLocation(output.getItem().getRegistryName().getNamespace(),
                    "smelting/__generated/" + ClassicStacks.digest(entry.getKey().serializeNBT().toString() + output.serializeNBT()));
                row.addProperty("id", id.toString());
                row.addProperty("recipe_id_canonical", false);
                row.addProperty("recipe_id_source", "generated_smelting");
                RecipeSourceMetadata.add(row, id, "recipe_id_namespace");
                row.addProperty("type", type);
                RecipeLayoutNormalizer.writeType(row, type);
                RecipeLayoutNormalizer.finishBaseRecipe(row);
                JsonArray alternatives = new JsonArray();
                for (ItemStack stack : context.stacks().expand(entry.getKey())) alternatives.add(context.stackJson(stack));
                JsonObject input = new JsonObject();
                input.add("alternatives", alternatives);
                input.addProperty("alternative_count", alternatives.size());
                JsonArray inputs = new JsonArray();
                inputs.add(input);
                row.add("ingredients", inputs);
                row.add("result", context.stackJson(output));
                row.addProperty("experience", furnace.getSmeltingExperience(output));
                data.add(row);
            } catch (Throwable failure) { context.report().error(ID, "smelting", failure); }
        }
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-recipes/v2");
        root.addProperty("selected_recipe_count", selectedRecipeCount);
        root.addProperty("count", data.size());
        root.addProperty("excluded_recipe_type_count", excludedRecipeTypeCount);
        root.addProperty("template_only_recipe_type_count", templateOnlyRecipeTypeCount);
        root.add("recipes", data);
        context.writeJson("recipes/recipes.json", root);
        // Only an intentionally absent GUI stage may publish an empty index.
        if (context.config().moduleEnabled("jei") && (!context.config().profile().includesImages()
            || !cn.mcmod.wiki.exporter.task.ExportPipeline.hasJei())) {
            context.writeJson("recipes/jei/categories.json", emptyViewerIndex(
                context.config().excludedRecipeTypes(), context.config().templateOnlyRecipeTypes()));
        }
        context.report().addCount(ID, "recipes", data.size());
        context.report().addCount(ID, "excluded_recipe_types", excludedRecipeTypeCount);
        context.report().addCount(ID, "template_only_recipes_omitted", templateOnlyRecipeTypeCount);
    }

    private static JsonObject recipeJson(ExportContext context, IRecipe recipe) {
        JsonObject json = new JsonObject();
        json.addProperty("id", recipe.getRegistryName().toString());
        RecipeSourceMetadata.add(json, recipe.getRegistryName(), "recipe_id_namespace");
        json.addProperty("type", "minecraft:crafting");
        RecipeLayoutNormalizer.write(json, recipe);
        json.addProperty("group", recipe.getGroup());
        json.addProperty("special", recipe.isDynamic());
        json.addProperty("incomplete", recipe.getIngredients().isEmpty() || recipe.getIngredients().stream().anyMatch(value -> value != Ingredient.EMPTY && value.getMatchingStacks().length == 0));

        JsonArray ingredients = new JsonArray();
        for (Ingredient ingredient : recipe.getIngredients()) {
            JsonObject ingredientJson = new JsonObject();
            JsonArray alternatives = new JsonArray();
            for (ItemStack stack : ingredient.getMatchingStacks()) {
                for (ItemStack value : context.stacks().expand(stack)) alternatives.add(context.stackJson(value));
            }
            ingredientJson.add("alternatives", alternatives);
            ingredientJson.addProperty("alternative_count", alternatives.size());
            ingredients.add(ingredientJson);
        }
        json.add("ingredients", ingredients);
        json.add("result", context.stackJson(recipe.getRecipeOutput()));

        if (recipe instanceof IShapedRecipe) {
            IShapedRecipe shaped = (IShapedRecipe) recipe;
            if (shaped.getRecipeWidth() > 0) json.addProperty("width", shaped.getRecipeWidth());
            if (shaped.getRecipeHeight() > 0) json.addProperty("height", shaped.getRecipeHeight());
        }
        JsonObject parameters = RecipeParameterExtractor.extract(recipe);
        json.addProperty("parameter_count", parameters.size());
        json.add("parameters", parameters);
        RecipeLayoutNormalizer.finishBaseRecipe(json);
        return json;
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
