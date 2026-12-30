package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportArchives;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceStageTest {
    @Test
    void emissiveElementIndicesSurviveModelProjection(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("cross_emissive.json");
        Files.writeString(file, "{\"elements\":[{}, {\"light_emission\":15,\"shade\":false}]}");
        assertEquals(15, ResourceStage.normalizeModel(file).get("1").getAsInt());
        var element = JsonParser.parseString(Files.readString(file)).getAsJsonObject()
            .getAsJsonArray("elements").get(1).getAsJsonObject();
        assertFalse(element.has("light_emission"));
        assertFalse(element.get("shade").getAsBoolean());
    }

    @Test
    void vanillaEditorMetadataIsRemovedBeforeIndexing(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("heavy_core.json");
        Files.writeString(file, "{\"texture_size\":[16,16],\"textures\":{\"all\":\"block/heavy_core\"}}");
        ResourceStage.normalizeModel(file);
        var model = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        assertFalse(model.has("texture_size"));
        assertEquals("block/heavy_core", model.getAsJsonObject("textures").get("all").getAsString());
    }

    @Test
    void visitsOneAssetPerStepAndIndexesTheSortedDependencyClosure(@TempDir Path directory) throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Path pack = directory.resolve("pack");
        write(pack, "minecraft/blockstates/stone.json", "{\"variants\": {\"\": {\"model\": \"example:mix\"}}}");
        write(pack, "minecraft/models/item/torch.json", "{\"parent\": \"example:mix\"}");
        write(pack, "example/models/mix.json", "{\"parent\": \"example:mix\", \"textures\": {\"all\": \"example:shared\"}}");
        write(pack, "example/textures/shared.png", "texture bytes");
        write(pack, "example/textures/shared.png.mcmeta", "{\"animation\": {}}");
        Path output = directory.resolve("out");
        Path indexPath = output.resolve("resources/index.json");
        var lookups = new ArrayList<ResourceLocation>();

        try (var manager = new MultiPackResourceManager(PackType.CLIENT_RESOURCES,
            List.of(packResources(pack))) {
            @Override
            public Optional<Resource> getResource(ResourceLocation id) {
                lookups.add(id);
                return super.getResource(id);
            }
        }) {
            var config = ExportConfig.fromSystemProperties(directory, false, "minecraft", ExportProfile.DATA);
            var context = new ExportContext(null, config, output, new ExportReport());
            var stage = new ResourceStage();
            stage.prepare(context, manager);
            assertTrue(lookups.isEmpty());
            StageResult result = StageResult.MORE_WORK;
            for (int step = 0; step < 20_000 && result == StageResult.MORE_WORK; step++) {
                assertFalse(Files.exists(indexPath));
                int before = lookups.size();
                result = stage.step(context);
                // A texture step also checks the presence of its optional .mcmeta.
                assertTrue(lookups.size() - before <= 2);
            }
            assertEquals(StageResult.DONE, result);
        }

        var index = JsonParser.parseString(Files.readString(indexPath)).getAsJsonObject();
        assertEquals(5, index.get("asset_count").getAsInt());
        assertEquals(3, index.get("dependency_count").getAsInt());
        var files = index.getAsJsonArray("files");
        var ids = new ArrayList<String>();
        var reasons = new ArrayList<String>();
        files.forEach(element -> {
            var file = element.getAsJsonObject();
            ids.add(file.get("id").getAsString());
            reasons.add(file.get("inclusion_reason").getAsString());
        });
        assertEquals(List.of("example:models/mix.json", "example:textures/shared.png", "example:textures/shared.png.mcmeta",
            "minecraft:blockstates/stone.json", "minecraft:models/item/torch.json"), ids);
        assertEquals(List.of("referenced_model", "model_texture", "texture_metadata", "registered_block", "registered_item"), reasons);
        assertEquals(1L, lookups.stream().filter(ResourceLocation.parse("example:models/mix.json")::equals).count());
        assertEquals("texture bytes", Files.readString(output.resolve("assets/example/textures/shared.png")));
    }

    @Test
    void followsDefinitionsAcrossConditionalCompositeSpecialAndMaterialFiles(@TempDir Path directory) throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Path pack = directory.resolve("pack");
        write(pack, "minecraft/items/clock.json", """
            {"model":{"type":"minecraft:select","cases":[{"when":"gui","model":{"type":"minecraft:composite",
              "models":[{"type":"minecraft:model","model":"external:item/face"},
                        {"type":"minecraft:special","base":"external:item/base","model":{"type":"minecraft:bed","texture":"external:red"}}]}}],
              "fallback":{"type":"minecraft:range_dispatch","entries":[{"threshold":0,
                "model":{"type":"minecraft:condition","on_true":{"model":"external:item/hand"},
                         "on_false":{"model":"external:item/other"}}}]}}}
            """);
        write(pack, "external/models/item/face.json", """
            {"parent":"external:item/parent","textures":{"layer0":"external:item/dial"}}
            """);
        write(pack, "external/models/item/hand.json", """
            {"loader":"neoforge:obj","model":"external:models/item/hand.obj"}
            """);
        for (String model : List.of("other", "parent", "base")) write(pack, "external/models/item/" + model + ".json", "{}");
        write(pack, "external/models/item/hand.obj", "mtllib hand.mtl");
        write(pack, "external/models/item/hand.mtl", "map_Kd -clamp on ../../textures/item/hand.png\nmap_Ks external:item/glint");
        for (String name : List.of("item/hand", "item/dial", "item/glint", "entity/bed/red")) {
            write(pack, "external/textures/" + name + ".png", name);
        }
        write(pack, "external/textures/orphan.png", "unreferenced");
        Path output = directory.resolve("export");
        try (var manager = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(packResources(pack)))) {
            var context = new ExportContext(null, ExportConfig.fromSystemProperties(directory, false, "minecraft", ExportProfile.DATA),
                output, new ExportReport());
            var stage = new ResourceStage();
            stage.prepare(context, manager);
            while (stage.step(context) == StageResult.MORE_WORK) {
                // Drain the same incremental queue as an export job.
            }
        }
        var index = JsonParser.parseString(Files.readString(output.resolve("resources/index.json"))).getAsJsonObject();
        assertEquals(11, index.get("asset_count").getAsInt());
        assertFalse(Files.exists(output.resolve("assets/minecraft/items/clock.json")));
        assertEquals("minecraft:select", index.getAsJsonObject("client_definitions")
            .getAsJsonObject("minecraft:items/clock.json").getAsJsonObject("model").get("type").getAsString());
        assertEquals(11, index.get("dependency_count").getAsInt());
        assertTrue(Files.exists(output.resolve("assets/external/textures/item/hand.png")));
        assertFalse(Files.exists(output.resolve("assets/external/textures/orphan.png")));
    }

    @Test
    void isolatesPackLookupFailuresAndPublishesOnlyFullyCopiedResources(@TempDir Path directory) throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Path pack = directory.resolve("pack");
        write(pack, "minecraft/models/item/torch.json", "{}");
        var destination = ExportArchives.reserve(directory, "resources");
        Path output = destination.staging();
        var stone = ResourceLocation.parse("minecraft:blockstates/stone.json");
        var torch = ResourceLocation.parse("minecraft:blockstates/torch.json");
        var packResources = packResources(pack);
        try (var manager = new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(packResources)) {
            @Override
            public Optional<Resource> getResource(ResourceLocation id) {
                if (stone.equals(id)) {
                    return Optional.of(new Resource(packResources, () -> new InputStream() {
                        private int remaining = 100;

                        @Override
                        public int read() throws IOException {
                            if (remaining-- > 0) {
                                return 'x';
                            }
                            throw new IOException("pack stream interrupted");
                        }
                    }));
                }
                if (torch.equals(id)) {
                    throw new IllegalStateException("pack lookup unavailable");
                }
                return super.getResource(id);
            }
        }) {
            var config = ExportConfig.fromSystemProperties(directory, false, "minecraft", ExportProfile.DATA);
            var context = new ExportContext(null, config, output, new ExportReport());
            var stage = new ResourceStage();
            stage.prepare(context, manager);
            StageResult result = StageResult.MORE_WORK;
            for (int step = 0; step < 20_000 && result == StageResult.MORE_WORK; step++) {
                result = stage.step(context);
            }
            assertEquals(StageResult.DONE, result);
        }
        var index = JsonParser.parseString(Files.readString(output.resolve("resources/index.json"))).getAsJsonObject();
        assertEquals(1, index.get("asset_count").getAsInt());
        assertEquals("minecraft:models/item/torch.json", index.getAsJsonArray("files")
            .get(0).getAsJsonObject().get("id").getAsString());
        try (var draft = ExportArchives.prepare(output, destination.archive(), "{}", () -> false)) {
            draft.publish();
        }
        try (var zip = new ZipFile(destination.archive().toFile())) {
            assertNull(zip.getEntry("assets/minecraft/blockstates/stone.json"));
            assertEquals(3, zip.size(), "only the manifest, index and complete asset are publishable");
        }
    }

    private static PathPackResources packResources(Path pack) {
        return new PathPackResources(new PackLocationInfo("pack", Component.literal("pack"), PackSource.DEFAULT, Optional.empty()), pack);
    }

    private static void write(Path pack, String resourcePath, String content) throws IOException {
        Path file = pack.resolve("assets").resolve(resourcePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
