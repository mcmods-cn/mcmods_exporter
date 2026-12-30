package cn.mcmod.wiki.exporter.stage;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorldgenDataStageTest {
    @Test
    void normalizesTopLevelStructureDefinitionForWebsiteImport() {
        JsonObject definition = new JsonParser().parse("{\n"
                + "  \"type\": \"minecraft:jigsaw\",\n"
                + "  \"biomes\": \"#minecraft:has_structure/village_desert\",\n"
                + "  \"step\": \"surface_structures\",\n"
                + "  \"terrain_adaptation\": \"beard_thin\",\n"
                + "  \"start_pool\": \"minecraft:village/desert/town_centers\",\n"
                + "  \"size\": 6,\n"
                + "  \"start_height\": {\"absolute\": 0},\n"
                + "  \"max_distance_from_center\": 80\n"
                + "}\n").getAsJsonObject();

        JsonObject summary = WorldgenDataStage.summarizeStructureDefinition(definition);

        assertEquals("minecraft:jigsaw", summary.get("structure_type").getAsString());
        assertEquals("#minecraft:has_structure/village_desert", summary.get("biomes").getAsString());
        assertEquals("surface_structures", summary.get("generation_step").getAsString());
        assertEquals("beard_thin", summary.get("terrain_adaptation").getAsString());
        assertEquals("minecraft:village/desert/town_centers", summary.get("start_pool").getAsString());
        assertEquals(6, summary.get("jigsaw_size").getAsInt());
        assertEquals(80, summary.get("max_distance_from_center").getAsInt());
    }

    @Test
    void readsJigsawSettingsFromConfiguredStructureFeature() {
        JsonObject summary = WorldgenDataStage.summarizeStructureDefinition(new JsonParser().parse("{\"type\":\"minecraft:village\", \"config\":{\"start_pool\":\"minecraft:village/plains/town_centers\",\"size\":6},\n"
                + " \"biomes\":\"#minecraft:has_structure/village_plains\"}\n"));
        assertEquals("minecraft:village", summary.get("structure_type").getAsString());
        assertEquals("minecraft:village/plains/town_centers", summary.get("start_pool").getAsString());
        assertEquals(6, summary.get("jigsaw_size").getAsInt());
    }

    @Test
    void nestsStructureSetPlacementUnderReferencedTopLevelStructures() {
        JsonObject definition = new JsonParser().parse("{\n"
                + "  \"structures\": [\n"
                + "    {\"structure\": \"minecraft:village_desert\", \"weight\": 1},\n"
                + "    {\"structure\": \"minecraft:village_plains\", \"weight\": 2}\n"
                + "  ],\n"
                + "  \"placement\": {\n"
                + "    \"type\": \"minecraft:random_spread\",\n"
                + "    \"spacing\": 34,\n"
                + "    \"separation\": 8\n"
                + "  }\n"
                + "}\n").getAsJsonObject();
        Map<String, JsonArray> references = new TreeMap<>();

        WorldgenDataStage.addStructureSetReferences(
            references,
            new ResourceLocation("minecraft", "villages"),
            definition
        );

        JsonObject desert = references.get("minecraft:village_desert").get(0).getAsJsonObject();
        assertEquals("minecraft:villages", desert.get("structure_set_id").getAsString());
        assertEquals(1, desert.get("weight").getAsInt());
        assertEquals("minecraft:random_spread", desert.get("placement_type").getAsString());
        assertEquals(34, desert.getAsJsonObject("placement").get("spacing").getAsInt());
    }

    @Test
    void normalizesPlacedAndConfiguredOreIntoOneCatalogEntry() {
        JsonObject placed = new JsonParser().parse("{\n"
                + "  \"feature\": \"example:tin_ore\",\n"
                + "  \"placement\": [\n"
                + "    {\"type\": \"minecraft:count\", \"count\": 12},\n"
                + "    {\n"
                + "      \"type\": \"minecraft:height_range\",\n"
                + "      \"height\": {\n"
                + "        \"type\": \"minecraft:uniform\",\n"
                + "        \"min_inclusive\": {\"absolute\": -32},\n"
                + "        \"max_inclusive\": {\"absolute\": 64}\n"
                + "      }\n"
                + "    },\n"
                + "    {\"type\": \"minecraft:biome\"}\n"
                + "  ]\n"
                + "}\n").getAsJsonObject();
        JsonObject configured = new JsonParser().parse("{\n"
                + "  \"type\": \"minecraft:ore\",\n"
                + "  \"config\": {\n"
                + "    \"size\": 9,\n"
                + "    \"discard_chance_on_air_exposure\": 0.25,\n"
                + "    \"targets\": [\n"
                + "      {\n"
                + "        \"target\": {\n"
                + "          \"predicate_type\": \"minecraft:tag_match\",\n"
                + "          \"tag\": \"minecraft:stone_ore_replaceables\"\n"
                + "        },\n"
                + "        \"state\": {\"Name\": \"example:tin_ore\"}\n"
                + "      },\n"
                + "      {\n"
                + "        \"target\": {\n"
                + "          \"predicate_type\": \"minecraft:tag_match\",\n"
                + "          \"tag\": \"minecraft:deepslate_ore_replaceables\"\n"
                + "        },\n"
                + "        \"state\": {\"Name\": \"example:deepslate_tin_ore\"}\n"
                + "      }\n"
                + "    ]\n"
                + "  }\n"
                + "}\n").getAsJsonObject();

        JsonObject summary = WorldgenDataStage.summarizePlacedFeature(placed, configured);

        assertEquals("minecraft:ore", summary.get("feature_type").getAsString());
        assertEquals("ore", summary.get("category").getAsString());
        assertEquals("example:tin_ore", summary.get("configured_feature_id").getAsString());
        assertEquals(2, summary.getAsJsonArray("outputs").size());
        assertEquals("example:deepslate_tin_ore", summary.getAsJsonArray("outputs")
            .get(0).getAsJsonObject().get("block_id").getAsString());
        assertEquals("#minecraft:stone_ore_replaceables", summary.getAsJsonArray("targets")
            .get(1).getAsString());
        assertEquals(9, summary.get("size").getAsInt());
        assertEquals(0.25, summary.get("discard_chance_on_air_exposure").getAsDouble());

        JsonObject placement = summary.getAsJsonObject("placement");
        assertEquals(12, placement.get("count").getAsInt());
        assertEquals("uniform", placement.get("distribution").getAsString());
        assertEquals(-32, placement.get("min_y").getAsInt());
        assertEquals(64, placement.get("max_y").getAsInt());
        assertEquals(true, placement.get("biome_filter").getAsBoolean());
    }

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
