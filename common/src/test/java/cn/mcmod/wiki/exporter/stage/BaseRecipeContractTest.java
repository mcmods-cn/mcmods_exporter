package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BaseRecipeContractTest {
    @Test
    void adapterIdentityDoesNotRequireASerializerRegistry() {
        JsonObject row = new JsonObject();
        row.addProperty("type", "minecraft:crafting");
        RecipeLayoutNormalizer.write(row, (Object) null);
        RecipeLayoutNormalizer.finishBaseRecipe(row);
        assertEquals("mcmods_exporter:legacy_crafting", row.get("serializer").getAsString());
        row.addProperty("type", "minecraft:smelting");
        RecipeLayoutNormalizer.finishBaseRecipe(row);
        assertEquals("mcmods_exporter:legacy_smelting", row.get("serializer").getAsString());
    }

    @Test
    void shapedNeedsAPositiveGridAndUnknownKeepsExplicitNull() {
        JsonObject row = new JsonObject();
        row.addProperty("type", "minecraft:crafting");
        row.addProperty("layout_kind", "shaped");
        row.addProperty("ordered", true);
        row.addProperty("width", 2);
        row.addProperty("height", 1);
        RecipeLayoutNormalizer.finishBaseRecipe(row);
        assertEquals("shaped", row.get("layout_kind").getAsString());
        assertTrue(row.get("ordered").getAsBoolean());
        row.addProperty("width", 0);
        RecipeLayoutNormalizer.finishBaseRecipe(row);
        assertEquals("unknown", row.get("layout_kind").getAsString());
        assertTrue(row.get("ordered").isJsonNull());
        assertFalse(row.has("height"));
        assertFalse(row.has("width"));
    }
}
