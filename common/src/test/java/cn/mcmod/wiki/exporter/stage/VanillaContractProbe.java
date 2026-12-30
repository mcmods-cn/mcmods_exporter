package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.StageResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.VanillaPackResourcesBuilder;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.context.ContextMap;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.block.entity.FuelValues;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Loads the actual mapped game's packs without a window, network connection, or test world. */
public final class VanillaContractProbe {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Path root = Path.of(args[0]);
        ExportConfig config = ExportConfig.fromSystemProperties(root, false, "minecraft", ExportProfile.DATA);
        var context = new ExportContext(null, config, root, new ExportReport());
        try (var data = new MultiPackResourceManager(PackType.SERVER_DATA, List.of(ServerPacksSource.createVanillaPackSource()))) {
            var layers = RegistryLayer.createRegistryAccess();
            var tags = TagLoader.loadTagsForExistingRegistries(data, layers.compositeAccess());
            var lookups = TagLoader.buildUpdatedLookups(layers.compositeAccess(), tags);
            var dynamic = RegistryDataLoader.load(data, lookups, RegistryDataLoader.WORLDGEN_REGISTRIES);
            tags.forEach(pending -> pending.apply());
            var access = layers.replaceFrom(RegistryLayer.WORLDGEN, dynamic).compositeAccess();
            verifyRecipes(context, data, access);
            verifyProperties(context, access);
        }
        verifyAssets(context);
    }

    private static void verifyRecipes(ExportContext context, ResourceManager data, RegistryAccess access) throws Exception {
        var manager = new RecipeManager(access) {
            void load() {
                var map = prepare(data, InactiveProfiler.INSTANCE);
                apply(map, data, InactiveProfiler.INSTANCE);
                finalizeRecipeLoading(FeatureFlags.DEFAULT_FLAGS);
            }
        };
        manager.load();
        var recipes = RecipeDataStage.selectedRecipes(manager.getRecipes(), context.config());
        int files = data.listResources("recipe", id -> id.getPath().endsWith(".json")).size();
        assertTrue(files > 1000);
        assertEquals(files, recipes.size(), "Every vanilla datapack recipe must be registered");
        var display = new ContextMap.Builder().withParameter(SlotDisplayContext.REGISTRIES, access)
            .withParameter(SlotDisplayContext.FUEL_VALUES, FuelValues.vanillaBurnTimes(access, FeatureFlags.DEFAULT_FLAGS))
            .create(SlotDisplayContext.CONTEXT);
        JsonArray rows = new JsonArray();
        int special = 0;
        for (var holder : recipes) {
            var row = new RecipeCapture(access, display).capture(holder, context.config());
            assertTrue(row.failures().isEmpty(), () -> row.id() + " " + row.failures());
            JsonObject json = row.json();
            assertEquals(holder.id().location().toString(), json.get("id").getAsString());
            assertEquals(json.get("serializer"), json.getAsJsonObject("recipe_data").get("type"));
            assertTrue(json.has("ordered"));
            if (holder.value().isSpecial()) {
                special++;
            } else {
                assertFalse(json.getAsJsonArray("ingredients").isEmpty(), row.id().toString());
                assertTrue(json.getAsJsonObject("result").has("item"), row.id().toString());
            }
            // No loader is running in this test JVM. Supply the known vanilla provenance.
            json.addProperty("source_mod_id", "minecraft");
            json.addProperty("source_mod_id_source", "recipe_id_namespace");
            json.addProperty("source_mod_version", SharedConstants.getCurrentVersion().getName());
            rows.add(json);
        }
        assertTrue(special > 0);
        write(context, "recipes.json", "mcmods-recipes/v2", "recipes", rows);
        System.out.printf("Verified %d/%d vanilla recipes including %d special recipes%n", rows.size(), files, special);
    }

    private static void verifyProperties(ExportContext context, RegistryAccess access) throws Exception {
        var enchantments = access.lookupOrThrow(Registries.ENCHANTMENT);
        JsonArray rows = new JsonArray();
        for (var entry : BuiltInRegistries.ITEM.entrySet()) {
            JsonObject json = new JsonObject();
            var id = entry.getKey().location();
            json.addProperty("id", id.toString());
            var item = entry.getValue();
            RegistryPropertyExtractor.addItemProperties(context, json, item, item.getDefaultInstance(), enchantments);
            switch (id.getPath()) {
                case "diamond_pickaxe" -> assertEquals(3, json.getAsJsonObject("tool").getAsJsonObject("tier").get("mining_level").getAsInt());
                case "netherite_chestplate" -> {
                    assertEquals(8, json.getAsJsonObject("armor").get("defense").getAsInt());
                    assertEquals("chest", json.get("equipment_slot").getAsString());
                    assertTrue(json.get("fire_resistant").getAsBoolean());
                }
                case "golden_apple" -> assertFalse(json.getAsJsonObject("food").getAsJsonArray("effects").isEmpty());
                case "mushroom_stew" -> assertEquals("minecraft:bowl", json.getAsJsonObject("food")
                    .getAsJsonObject("using_converts_to").get("item").getAsString());
            }
            rows.add(json);
        }
        write(context, "items.json", "mcmods-registry/v1", "entries", rows);
        System.out.printf("Verified %d vanilla item property rows%n", rows.size());
    }

    private static void write(ExportContext context, String path, String version, String key, JsonArray rows) throws Exception {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", version);
        if (key.equals("entries")) root.addProperty("registry", "items");
        root.addProperty("count", rows.size());
        root.add(key, rows);
        context.writeJson(path, root);
    }

    private static void verifyAssets(ExportContext context) throws Exception {
        var pack = new VanillaPackResourcesBuilder().pushJarResources().exposeNamespace("minecraft")
            .build(new PackLocationInfo("vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.empty()));
        try (var manager = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(pack))) {
            ResourceStage stage = new ResourceStage();
            stage.prepare(context, manager);
            while (stage.step(context) == StageResult.MORE_WORK) {
                // Run the normal per-resource queue.
            }
            var index = JsonParser.parseString(Files.readString(context.root().resolve("resources/index.json"))).getAsJsonObject();
            var paths = new java.util.HashSet<String>();
            for (var file : index.getAsJsonArray("files")) {
                var row = file.getAsJsonObject();
                assertTrue(paths.add(row.get("id").getAsString()));
                assertEquals(row.get("size_bytes").getAsLong(), Files.size(context.root().resolve(row.get("path").getAsString())));
            }
            var definitions = index.getAsJsonObject("client_definitions");
            for (String id : definitions.keySet()) {
                assertTrue(paths.add(id), id);
                assertTrue(definitions.get(id).isJsonObject(), id);
            }
            for (String folder : List.of("items", "blockstates", "models/item", "models/block", "textures/item")) {
                var resources = manager.listResources(folder, id -> id.getPath().endsWith(".json") || id.getPath().endsWith(".png"));
                assertFalse(resources.isEmpty(), folder);
                resources.keySet().forEach(id -> assertTrue(paths.contains(id.toString()), id.toString()));
            }
            for (String file : List.of("items/clock.json", "models/item/clock_00.json", "models/item/clock_63.json",
                "blockstates/item_frame.json", "models/block/glow_item_frame_map.json",
                "textures/trims/items/helmet_trim.png", "textures/trims/color_palettes/quartz.png",
                "blockstates/oak_stairs.json", "textures/item/clock_63.png", "textures/block/oak_planks.png",
                "models/item/bundle_open_back.json", "models/item/chest.json", "textures/entity/chest/normal.png",
                "equipment/leather.json", "textures/entity/equipment/humanoid/leather_overlay.png")) {
                assertTrue(paths.contains("minecraft:" + file), file);
            }
            System.out.printf("Verified %d vanilla client assets%n", paths.size());
        }
    }
}
