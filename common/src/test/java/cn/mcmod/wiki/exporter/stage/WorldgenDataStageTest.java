package cn.mcmod.wiki.exporter.stage;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorldgenDataStageTest {
    @Test
    void normalizesLootPoolsAndNestedEntriesForWebsiteRendering() {
        JsonObject definition = new JsonParser().parse("{\n"
                + "  \"type\": \"minecraft:chest\",\n"
                + "  \"pools\": [\n"
                + "    {\n"
                + "      \"rolls\": 2,\n"
                + "      \"bonus_rolls\": 0,\n"
                + "      \"conditions\": [\n"
                + "        {\"condition\": \"minecraft:random_chance\", \"chance\": 0.75}\n"
                + "      ],\n"
                + "      \"entries\": [\n"
                + "        {\n"
                + "          \"type\": \"minecraft:item\",\n"
                + "          \"name\": \"minecraft:diamond\",\n"
                + "          \"weight\": 2,\n"
                + "          \"functions\": [\n"
                + "            {\"function\": \"minecraft:set_count\", \"count\": 3}\n"
                + "          ]\n"
                + "        },\n"
                + "        {\n"
                + "          \"type\": \"minecraft:alternatives\",\n"
                + "          \"children\": [\n"
                + "            {\"type\": \"minecraft:tag\", \"name\": \"minecraft:planks\"},\n"
                + "            {\"type\": \"minecraft:loot_table\", \"value\": \"example:nested\"}\n"
                + "          ]\n"
                + "        }\n"
                + "      ]\n"
                + "    }\n"
                + "  ]\n"
                + "}\n").getAsJsonObject();
        JsonObject nested = new JsonParser().parse("{\n"
                + "  \"pools\": [\n"
                + "    {\n"
                + "      \"rolls\": 1,\n"
                + "      \"entries\": [\n"
                + "        {\"type\": \"minecraft:item\", \"name\": \"minecraft:gold_ingot\"}\n"
                + "      ]\n"
                + "    }\n"
                + "  ]\n"
                + "}\n").getAsJsonObject();

        JsonArray pools = WorldgenDataStage.normalizeLootPools(
            definition,
            ImmutableMap.of("example:nested", nested)
        );

        assertEquals(1, pools.size());
        JsonObject pool = pools.get(0).getAsJsonObject();
        assertEquals(0, pool.get("pool_index").getAsInt());
        assertEquals(2, pool.get("rolls").getAsInt());
        assertEquals("minecraft:random_chance", pool.getAsJsonArray("condition_types").get(0).getAsString());
        assertEquals(2, pool.get("entry_count").getAsInt());
        assertEquals("minecraft:diamond", pool.getAsJsonArray("entries").get(0)
            .getAsJsonObject().get("item_id").getAsString());
        JsonObject alternatives = pool.getAsJsonArray("entries").get(1).getAsJsonObject();
        assertEquals("alternatives", alternatives.get("entry_kind").getAsString());
        assertEquals(2, alternatives.get("child_count").getAsInt());
        assertEquals("example:nested", alternatives.getAsJsonArray("children").get(1)
            .getAsJsonObject().get("loot_table_id").getAsString());
        assertEquals("minecraft:diamond", pool.getAsJsonArray("possible_item_ids").get(0).getAsString());
        assertEquals("minecraft:gold_ingot", pool.getAsJsonArray("possible_item_ids").get(1).getAsString());
        assertEquals("minecraft:planks", pool.getAsJsonArray("possible_item_tags").get(0).getAsString());
    }

    @Test
    void classifiesBlockChestAndEntityLootTables() {
        assertEquals("block", WorldgenDataStage.lootTableCategory(new ResourceLocation("example", "blocks/machine")));
        assertEquals("chest", WorldgenDataStage.lootTableCategory(new ResourceLocation("example", "chests/lab")));
        assertEquals("entity", WorldgenDataStage.lootTableCategory(new ResourceLocation("example", "entities/robot")));
        assertEquals("fishing", WorldgenDataStage.lootTableCategory(new ResourceLocation("minecraft", "gameplay/fishing")));
        assertEquals("fishing", WorldgenDataStage.lootTableCategory(new ResourceLocation("minecraft", "gameplay/fishing/treasure")));
        assertEquals("gameplay", WorldgenDataStage.lootTableCategory(new ResourceLocation("example", "gameplay/reward")));
    }
}
