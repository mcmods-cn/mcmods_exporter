package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import com.google.gson.JsonObject;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.context.ContextKeySet;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeBookCategories;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

class RecipeCaptureTest {
    private ExportConfig config;
    private RecipeCapture capture;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void setup(@TempDir Path root) {
        config = ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.DATA);
        var access = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var display = new ContextMap.Builder().withParameter(SlotDisplayContext.REGISTRIES, access)
            .create(new ContextKeySet.Builder().required(SlotDisplayContext.REGISTRIES).build());
        capture = new RecipeCapture(access, display);
    }

    private static RecipeHolder<?> holder(String id, Recipe<?> recipe) {
        return new RecipeHolder<>(ResourceKey.create(Registries.RECIPE, ResourceLocation.parse(id)), recipe);
    }

    @Test
    void preservesShapedHolesAlternativesAndResultComponents() {
        var result = new ItemStack(Items.STICK, 4);
        result.set(DataComponents.CUSTOM_NAME, Component.literal("Fixture"));
        var pattern = ShapedRecipePattern.of(Map.of('A', Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS)), "A ", " A");
        var recipe = new ShapedRecipe("test", CraftingBookCategory.MISC, pattern, result);
        var row = capture.capture(holder("example:diagonal", recipe), config);
        assertTrue(row.failures().isEmpty(), () -> row.failures().toString());
        JsonObject json = row.json();
        assertEquals("example:diagonal", json.get("id").getAsString());
        assertTrue(json.get("ordered").getAsBoolean());
        assertEquals("minecraft:crafting_shaped", json.get("serializer").getAsString());
        assertEquals(2, json.get("width").getAsInt());
        assertEquals(List.of(2, 0, 0, 2), json.getAsJsonArray("ingredients").asList().stream()
            .map(slot -> slot.getAsJsonObject().get("alternative_count").getAsInt()).toList());
        assertEquals(4, json.getAsJsonObject("result").get("count").getAsInt());
        assertTrue(json.getAsJsonObject("result").get("components").getAsString().contains("Fixture"));
        assertTrue(json.getAsJsonObject("recipe_data").has("pattern"));
    }

    @Test
    void recipeMapPreservesDistinctIdsAndCookingParameters() {
        var cooking = new SmeltingRecipe("ore", CookingBookCategory.MISC, Ingredient.of(Items.IRON_ORE),
            new ItemStack(Items.IRON_INGOT), 0.7F, 180);
        var shapeless = new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.IRON_INGOT),
            List.of(Ingredient.of(Items.IRON_NUGGET), Ingredient.of(Items.IRON_NUGGET)));
        var map = RecipeMap.create(List.of(holder("test:z", cooking), holder("test:a", shapeless)));
        var selected = RecipeDataStage.selectedRecipes(map.values(), config);
        assertEquals(2, selected.size());
        var first = capture.capture(selected.getFirst(), config).json();
        assertFalse(first.get("ordered").getAsBoolean());
        assertEquals(2, first.getAsJsonArray("ingredients").size());
        var last = capture.capture(selected.getLast(), config).json();
        assertEquals(180, last.get("cooking_time_ticks").getAsInt());
        assertEquals(0.7F, last.get("experience").getAsFloat());
        assertTrue(last.get("ordered").isJsonNull());
        assertEquals("minecraft:iron_ingot", last.getAsJsonObject("result").get("item").getAsString());
    }

    @Test
    void smithingDoesNotShiftOptionalSlots() {
        var recipe = new SmithingTransformRecipe(Optional.empty(), Optional.of(Ingredient.of(Items.IRON_SWORD)),
            Optional.of(Ingredient.of(Items.DIAMOND)), new ItemStack(Items.DIAMOND_SWORD));
        var json = capture.capture(holder("test:upgrade", recipe), config).json();
        assertEquals(3, json.getAsJsonArray("ingredients").size());
        assertEquals(0, json.getAsJsonArray("ingredients").get(0).getAsJsonObject().get("alternative_count").getAsInt());
        assertEquals("minecraft:diamond_sword", json.getAsJsonObject("result").get("item").getAsString());
    }

    @Test
    void clientDisplayDoesNotManufactureCanonicalIdentity() {
        var recipe = new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.STICK, 2),
            List.of(Ingredient.of(Items.BAMBOO)));
        var entry = new RecipeDisplayEntry(new RecipeDisplayId(42), recipe.display().getFirst(),
            OptionalInt.empty(), RecipeBookCategories.CRAFTING_MISC, Optional.empty());
        var json = capture.clientDisplay(entry, config);
        assertFalse(json.has("id"));
        assertFalse(json.has("serializer"));
        assertFalse(json.get("recipe_id_canonical").getAsBoolean());
        assertEquals(42, json.get("display_index").getAsInt());
        assertFalse(json.get("ordered").getAsBoolean());
        assertEquals("minecraft:bamboo", json.getAsJsonArray("ingredients").get(0).getAsJsonObject()
            .getAsJsonArray("alternatives").get(0).getAsJsonObject().get("item").getAsString());
    }
}
