package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.PlacementInfo;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.SingleItemRecipe;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.SmithingRecipeDisplay;
import net.minecraft.world.item.crafting.display.StonecutterRecipeDisplay;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Runs entirely on the thread owning the recipe. Only JSON and diagnostics leave that thread. */
final class RecipeCapture {
    private final RegistryAccess access;
    private final ContextMap displayContext;
    private final List<Throwable> failures = new ArrayList<>();

    RecipeCapture(RegistryAccess access, ContextMap displayContext) {
        this.access = access;
        this.displayContext = displayContext;
    }

    record Row(ResourceLocation id, JsonObject json, JsonObject layout, List<Throwable> failures) {}

    Row capture(RecipeHolder<?> holder, ExportConfig config) {
        failures.clear();
        ResourceLocation id = holder.id().location();
        Recipe<?> recipe = holder.value();
        JsonObject json = new JsonObject();
        json.addProperty("id", id.toString());
        String type = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType()).toString();
        json.addProperty("type", type);
        JsonObject layout = new JsonObject();
        RecipeLayoutNormalizer.write(layout, recipe);
        if (config.excludesRecipeType(type) || config.exportsRecipeTypeTemplatesOnly(type)) {
            return new Row(id, json, layout, List.of());
        }
        layout.entrySet().forEach(entry -> json.add(entry.getKey(), entry.getValue()));
        var serializer = BuiltInRegistries.RECIPE_SERIALIZER.getKey(recipe.getSerializer());
        if (serializer != null) json.addProperty("serializer", serializer.toString());
        json.addProperty("group", recipe.group());
        json.addProperty("special", recipe.isSpecial());

        // Preserve mod-specific fields, tags, component predicates and multi-output recipes
        // alongside the v2 item projection. A mod with a read-only codec still gets a row.
        try {
            var ops = RegistryOps.create(JsonOps.INSTANCE, access);
            json.add("recipe_data", Recipe.CODEC.encodeStart(ops, recipe).getOrThrow());
        } catch (Throwable failure) {
            recordFailure(failure);
        }

        List<RecipeDisplay> displays = List.of();
        try {
            displays = recipe.display();
        } catch (Throwable failure) {
            recordFailure(failure);
        }
        JsonArray ingredients = new JsonArray();
        try {
            List<Optional<Ingredient>> slots = ingredients(recipe);
            boolean incomplete = slots.isEmpty() && !recipe.isSpecial();
            for (Optional<Ingredient> slot : slots) {
                if (slot.isEmpty()) {
                    ingredients.add(alternatives(List.of()));
                    continue;
                }
                try {
                    var ingredient = slot.orElseThrow();
                    // A custom ingredient can expose component-bearing stacks only via
                    // its display, while items() contains just the registry holders.
                    List<ItemStack> stacks;
                    try {
                        stacks = ingredient.display().resolveForStacks(displayContext);
                    } catch (Throwable failure) {
                        recordFailure(failure);
                        stacks = List.of();
                    }
                    if (stacks.isEmpty()) stacks = ingredient.items().map(ItemStack::new).toList();
                    incomplete |= stacks.isEmpty();
                    ingredients.add(alternatives(stacks));
                } catch (Throwable failure) {
                    recordFailure(failure);
                    JsonObject unavailable = alternatives(List.of());
                    unavailable.addProperty("alternatives_unavailable", true);
                    ingredients.add(unavailable);
                }
            }
            json.addProperty("incomplete", incomplete);
        } catch (Throwable failure) {
            recordFailure(failure);
        }
        if (ingredients.isEmpty() && !displays.isEmpty()) {
            addDisplayInputs(ingredients, displays.getFirst());
            if (!ingredients.isEmpty()) json.addProperty("incomplete", false);
        }
        json.add("ingredients", ingredients);
        ItemStack result = ItemStack.EMPTY;
        for (RecipeDisplay display : displays) {
            try {
                result = display.result().resolveForFirstStack(displayContext);
                if (!result.isEmpty()) break;
            } catch (Throwable failure) {
                recordFailure(failure);
            }
        }
        if (result.isEmpty() && json.has("recipe_data") && json.get("recipe_data").isJsonObject()) {
            var encoded = json.getAsJsonObject("recipe_data").get("result");
            if (encoded != null) {
                try {
                    var ops = RegistryOps.create(JsonOps.INSTANCE, access);
                    result = ItemStack.CODEC.parse(ops, encoded).result().orElse(ItemStack.EMPTY);
                } catch (Throwable failure) {
                    recordFailure(failure);
                }
            }
        }
        json.add("result", stack(result));
        if (recipe instanceof ShapedRecipe shaped) {
            json.addProperty("width", shaped.getWidth());
            json.addProperty("height", shaped.getHeight());
        }
        if (recipe instanceof AbstractCookingRecipe cooking) {
            json.addProperty("cooking_time_ticks", cooking.cookingTime());
            json.addProperty("experience", cooking.experience());
        }
        JsonObject parameters = RecipeParameterExtractor.extract(recipe);
        json.addProperty("parameter_count", parameters.size());
        json.add("parameters", parameters);
        RecipeLayoutNormalizer.finishBaseRecipe(json);
        return new Row(id, json, layout, List.copyOf(failures));
    }

    static List<Optional<Ingredient>> ingredients(Recipe<?> recipe) {
        if (recipe instanceof ShapedRecipe shaped) return shaped.getIngredients();
        if (recipe instanceof SmithingRecipe smithing) {
            return List.of(smithing.templateIngredient(), smithing.baseIngredient(), smithing.additionIngredient());
        }
        if (recipe instanceof SingleItemRecipe single) return List.of(Optional.of(single.input()));
        PlacementInfo placement = recipe.placementInfo();
        List<Ingredient> inputs = placement.ingredients();
        if (placement.slotsToIngredientIndex().isEmpty()) return inputs.stream().map(Optional::of).toList();
        return placement.slotsToIngredientIndex().intStream().mapToObj(index ->
            index == PlacementInfo.EMPTY_SLOT ? Optional.<Ingredient>empty() : Optional.of(inputs.get(index))).toList();
    }

    /** Display IDs are connection-local integers. Never reuse them as registry keys or source namespaces. */
    JsonObject clientDisplay(RecipeDisplayEntry entry, ExportConfig config) {
        RecipeDisplay display = entry.display();
        ItemStack station = display.craftingStation().resolveForFirstStack(displayContext);
        String type = switch (display) {
            case ShapedCraftingRecipeDisplay ignored -> "minecraft:crafting";
            case ShapelessCraftingRecipeDisplay ignored -> "minecraft:crafting";
            case StonecutterRecipeDisplay ignored -> "minecraft:stonecutting";
            case SmithingRecipeDisplay ignored -> "minecraft:smithing";
            case FurnaceRecipeDisplay ignored -> station.is(Items.BLAST_FURNACE) ? "minecraft:blasting"
                : station.is(Items.SMOKER) ? "minecraft:smoking" : station.is(Items.CAMPFIRE) ? "minecraft:campfire_cooking"
                : station.is(Items.FURNACE) ? "minecraft:smelting" : null;
            default -> null;
        };
        if (type != null && (config.excludesRecipeType(type) || config.exportsRecipeTypeTemplatesOnly(type))) return null;
        if (type == null && (!config.excludedRecipeTypes().isEmpty() || !config.templateOnlyRecipeTypes().isEmpty())) return null;
        JsonObject row = new JsonObject();
        row.addProperty("display_index", entry.id().index());
        row.addProperty("recipe_id_canonical", false);
        if (type != null) row.addProperty("type", type);
        row.add("crafting_station", stack(station));
        if (display instanceof ShapedCraftingRecipeDisplay shaped) {
            row.addProperty("width", shaped.width());
            row.addProperty("height", shaped.height());
            row.addProperty("ordered", true);
        } else if (display instanceof ShapelessCraftingRecipeDisplay) {
            row.addProperty("ordered", false);
        } else {
            row.add("ordered", com.google.gson.JsonNull.INSTANCE);
        }
        if (display instanceof FurnaceRecipeDisplay furnace) {
            row.addProperty("cooking_time_ticks", furnace.duration());
            row.addProperty("experience", furnace.experience());
        }
        JsonArray slots = new JsonArray();
        addDisplayInputs(slots, display);
        if (slots.isEmpty()) entry.craftingRequirements().ifPresent(inputs ->
            inputs.forEach(input -> slots.add(alternatives(input.items().map(ItemStack::new).toList()))));
        row.add("ingredients", slots);
        row.add("result", stack(display.result().resolveForFirstStack(displayContext)));
        return row;
    }

    private void addDisplayInputs(JsonArray target, RecipeDisplay display) {
        List<SlotDisplay> slots = switch (display) {
            case ShapedCraftingRecipeDisplay shaped -> shaped.ingredients();
            case ShapelessCraftingRecipeDisplay shapeless -> shapeless.ingredients();
            case FurnaceRecipeDisplay cooking -> List.of(cooking.ingredient());
            case StonecutterRecipeDisplay cutting -> List.of(cutting.input());
            case SmithingRecipeDisplay smithing -> List.of(smithing.template(), smithing.base(), smithing.addition());
            default -> List.of();
        };
        for (SlotDisplay slot : slots) {
            try {
                target.add(alternatives(slot.resolveForStacks(displayContext)));
            } catch (Throwable failure) {
                recordFailure(failure);
                var missing = alternatives(List.of());
                missing.addProperty("alternatives_unavailable", true);
                target.add(missing);
            }
        }
    }

    private JsonObject alternatives(List<ItemStack> stacks) {
        JsonArray alternatives = new JsonArray();
        stacks.stream().filter(stack -> !stack.isEmpty()).forEach(stack -> alternatives.add(stack(stack)));
        JsonObject slot = new JsonObject();
        slot.add("alternatives", alternatives);
        slot.addProperty("alternative_count", alternatives.size());
        return slot;
    }

    private JsonObject stack(ItemStack stack) {
        return ExportContext.stackJson(stack, access, (id, failure) -> recordFailure(failure));
    }

    List<Throwable> failures() { return List.copyOf(failures); }

    private void recordFailure(Throwable failure) {
        ExportReport.rethrowFatal(failure);
        failures.add(failure);
    }
}
