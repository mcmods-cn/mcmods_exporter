package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.TestFiles;
import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportArchives;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import net.minecraft.client.resources.*;
import net.minecraft.client.resources.data.MetadataSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceStageTest {
    @Test
    void visitsOneAssetPerStepAndIndexesTheSortedDependencyClosure(@TempDir Path directory) throws IOException {
        Path pack = directory.resolve("pack");
        write(pack, "minecraft/blockstates/stone.json", "{\"variants\": {\"\": {\"model\": \"example:mix\"}}}");
        write(pack, "minecraft/models/item/torch.json", "{\"parent\": \"example:mix\"}");
        write(pack, "example/models/mix.json", "{\"parent\": \"example:mix\", \"textures\": {\"all\": \"example:shared\"}}");
        write(pack, "example/textures/shared.png", "texture bytes");
        write(pack, "example/textures/shared.png.mcmeta", "{\"animation\": {}}");
        Path output = directory.resolve("out");
        Path indexPath = output.resolve("resources/index.json");
        ArrayList<ResourceLocation> lookups = new ArrayList<>();

        {
            SimpleReloadableResourceManager manager = new SimpleReloadableResourceManager(new MetadataSerializer()) {
            { reloadResourcePack(new FolderResourcePack(pack.toFile())); }
            @Override
            public IResource getResource(ResourceLocation id) throws IOException {
                lookups.add(id);
                return super.getResource(id);
            }
            };
            ExportConfig config = ExportConfig.fromSystemProperties(directory, false, "minecraft", ExportProfile.DATA);
            ExportContext context = new ExportContext(null, config, output, new ExportReport());
            ResourceStage stage = new ResourceStage();
            stage.prepare(manager, ImmutableList.of(new ResourceLocation("minecraft:stone"), new ResourceLocation("minecraft:torch")),
                ImmutableList.of(new ResourceLocation("minecraft:torch")));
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

        JsonObject index = new JsonParser().parse(TestFiles.readString(indexPath)).getAsJsonObject();
        assertEquals(5, index.get("asset_count").getAsInt());
        assertEquals(3, index.get("dependency_count").getAsInt());
        JsonArray files = index.getAsJsonArray("files");
        ArrayList<String> ids = new ArrayList<>();
        ArrayList<String> reasons = new ArrayList<>();
        files.forEach(element -> {
            JsonObject file = element.getAsJsonObject();
            ids.add(file.get("id").getAsString());
            reasons.add(file.get("inclusion_reason").getAsString());
        });
        assertEquals(ImmutableList.of("example:models/mix.json", "example:textures/shared.png", "example:textures/shared.png.mcmeta",
            "minecraft:blockstates/stone.json", "minecraft:models/item/torch.json"), ids);
        assertEquals(ImmutableList.of("referenced_model", "model_texture", "texture_metadata", "registered_block", "registered_item"), reasons);
        assertEquals(1L, lookups.stream().filter(new ResourceLocation("example:models/mix.json")::equals).count());
        assertEquals("texture bytes", TestFiles.readString(output.resolve("assets/example/textures/shared.png")));
    }

    @Test
    void isolatesPackLookupFailuresAndPublishesOnlyFullyCopiedResources(@TempDir Path directory) throws IOException {
        Path pack = directory.resolve("pack");
        write(pack, "minecraft/models/item/torch.json", "{}");
        ExportArchives.Destination destination = ExportArchives.reserve(directory, "resources");
        Path output = destination.staging();
        ResourceLocation stone = new ResourceLocation("minecraft:blockstates/stone.json");
        ResourceLocation torch = new ResourceLocation("minecraft:blockstates/torch.json");
        FolderResourcePack packResources = new FolderResourcePack(pack.toFile());
        {
            SimpleReloadableResourceManager manager = new SimpleReloadableResourceManager(new MetadataSerializer()) {
            { reloadResourcePack(packResources); }
            @Override
            public IResource getResource(ResourceLocation id) throws IOException {
                if (stone.equals(id)) {
                    return new SimpleResource("pack", id, new InputStream() {
                        private int remaining = 100;

                        @Override
                        public int read() throws IOException {
                            if (remaining-- > 0) {
                                return 'x';
                            }
                            throw new IOException("pack stream interrupted");
                        }
                    }, null, new MetadataSerializer());
                }
                if (torch.equals(id)) {
                    throw new IllegalStateException("pack lookup unavailable");
                }
                return super.getResource(id);
            }
            };
            ExportConfig config = ExportConfig.fromSystemProperties(directory, false, "minecraft", ExportProfile.DATA);
            ExportContext context = new ExportContext(null, config, output, new ExportReport());
            ResourceStage stage = new ResourceStage();
            stage.prepare(manager, ImmutableList.of(new ResourceLocation("minecraft:stone"), new ResourceLocation("minecraft:torch")),
                ImmutableList.of(new ResourceLocation("minecraft:torch")));
            StageResult result = StageResult.MORE_WORK;
            for (int step = 0; step < 20_000 && result == StageResult.MORE_WORK; step++) {
                result = stage.step(context);
            }
            assertEquals(StageResult.DONE, result);
        }
        JsonObject index = new JsonParser().parse(TestFiles.readString(output.resolve("resources/index.json"))).getAsJsonObject();
        assertEquals(1, index.get("asset_count").getAsInt());
        assertEquals("minecraft:models/item/torch.json", index.getAsJsonArray("files")
            .get(0).getAsJsonObject().get("id").getAsString());
        try (ExportArchives.PreparedArchive draft = ExportArchives.prepare(output, destination.archive(), "{}", () -> false)) {
            draft.publish();
        }
        try (ZipFile zip = new ZipFile(destination.archive().toFile())) {
            assertNull(zip.getEntry("assets/minecraft/blockstates/stone.json"));
            assertEquals(3, zip.size(), "only the manifest, index and complete asset are publishable");
        }
    }

    private static void write(Path pack, String resourcePath, String content) throws IOException {
        Path file = pack.resolve("assets").resolve(resourcePath);
        Files.createDirectories(file.getParent());
        TestFiles.writeString(file, content);
    }
}
