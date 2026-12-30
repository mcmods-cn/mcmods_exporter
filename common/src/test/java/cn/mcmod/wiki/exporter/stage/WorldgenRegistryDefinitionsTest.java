package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.common.collect.ImmutableSet;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryWriteOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldgenRegistryDefinitionsTest {
    @Test
    void includesAllNaturalGenerationCodecsOn1165() {
        Bootstrap.bootStrap();
        Set<ResourceKey<?>> keys = new HashSet<ResourceKey<?>>();
        WorldgenRegistryDefinitions.types().forEach(type -> keys.add(type.key));
        assertTrue(keys.containsAll(ImmutableSet.of(Registry.BIOME_REGISTRY, Registry.CONFIGURED_FEATURE_REGISTRY,
            Registry.CONFIGURED_CARVER_REGISTRY, Registry.CONFIGURED_STRUCTURE_FEATURE_REGISTRY, Registry.CONFIGURED_SURFACE_BUILDER_REGISTRY)));
        assertEquals("minecraft:worldgen/configured_structure_feature", Registry.CONFIGURED_STRUCTURE_FEATURE_REGISTRY.location().toString());
        assertEquals("minecraft:dimension", Registry.LEVEL_STEM_REGISTRY.location().toString());
    }

    @Test
    void liveBiomeTracksPlacedFeaturesAndCarversByGenerationStep() {
        Bootstrap.bootStrap();
        RegistryAccess access = RegistryAccess.builtin();
        Biome plains = access.registryOrThrow(Registry.BIOME_REGISTRY).get(new ResourceLocation("minecraft:plains"));
        TreeMap<String, WorldgenDataStage.GenerationUse> features = new TreeMap<>();
        TreeMap<String, WorldgenDataStage.GenerationUse> carvers = new TreeMap<>();
        WorldgenDataStage.addLiveBiomeUses(access, "fixture:plains", plains, features, carvers);
        JsonObject ore = new JsonObject();
        WorldgenDataStage.addGenerationUse(ore, features.get("minecraft:ore_diamond"));
        assertEquals("underground_ores", ore.get("generation_step").getAsString());
        assertEquals("fixture:plains", ore.getAsJsonArray("resolved_biome_ids").get(0).getAsString());
        JsonObject cave = new JsonObject();
        WorldgenDataStage.addGenerationUse(cave, carvers.get("minecraft:cave"));
        assertEquals("air", cave.get("generation_step").getAsString());
    }

    @Test
    void resolvesRealDecoratedDiamondOreUsingTheWorldCodec() {
        Bootstrap.bootStrap();
        RegistryAccess access = RegistryAccess.builtin();
        ResourceLocation id = new ResourceLocation("minecraft:ore_diamond");
        ConfiguredFeature<?, ?> feature =
            access.registryOrThrow(Registry.CONFIGURED_FEATURE_REGISTRY).get(id);
        JsonElement encoded = ConfiguredFeature.DIRECT_CODEC
            .encodeStart(RegistryWriteOps.create(JsonOps.INSTANCE, access), feature)
            .result().get();
        JsonObject summary = WorldgenDataStage.summarizeLegacyFeature(id.toString(), encoded);
        assertEquals("minecraft:ore", summary.get("feature_type").getAsString());
        assertEquals("minecraft:diamond_ore", summary.getAsJsonArray("outputs").get(0).getAsJsonObject().get("block_id").getAsString());
        assertTrue(summary.getAsJsonArray("targets").size() > 0, encoded.toString());
        JsonObject placement = summary.getAsJsonObject("placement");
        assertEquals(0, placement.get("min_y").getAsInt());
        assertEquals(15, placement.get("max_y").getAsInt());
        assertTrue(placement.getAsJsonArray("decorators").size() > 0);
    }

    @Test
    void encodesOneEntryPerStepAndKeepsForeignDependenciesOutsideSelectedCatalog(@TempDir Path dir) {
        Bootstrap.bootStrap();
        ResourceKey<Registry<String>> key = ResourceKey.<String>createRegistryKey(new ResourceLocation("fixture", "features"));
        MappedRegistry<String> registry = new MappedRegistry<>(key, Lifecycle.stable());
        Registry.register(registry, new ResourceLocation("fixture", "placed"), "selected");
        Registry.register(registry, new ResourceLocation("base", "feature"), "dependency");
        RegistryAccess access = RegistryAccess.builtin();
        AtomicInteger calls = new AtomicInteger();
        Codec<String> codec = Codec.STRING.xmap(value -> value, value -> {
            calls.incrementAndGet();
            return value;
        });
        WorldgenRegistryDefinitions definitions = new WorldgenRegistryDefinitions(access,
            Collections.emptyIterator(), ImmutableSet.of("fixture:features"));
        ExportConfig config = ExportConfig.fromSystemProperties(dir, false, "fixture", ExportProfile.DATA);
        ExportContext context = new ExportContext(null, config, dir, new ExportReport());

        definitions.select(context, registry, codec);
        boolean finished;
        do {
            int before = calls.get();
            finished = definitions.finishedAfterStep(context);
            assertTrue(calls.get() - before <= 1);
        } while (!finished);
        assertEquals(2, calls.get());
        Map<String, JsonElement> selected = definitions.selected.get("fixture:features");
        Map<String, JsonElement> dependencies = definitions.dependencies.get("fixture:features");
        assertEquals(ImmutableSet.of("fixture:placed"), selected.keySet());
        assertEquals(ImmutableSet.of("fixture:placed", "base:feature"), dependencies.keySet());
        assertSame(selected.get("fixture:placed"), dependencies.get("fixture:placed"));
    }
}
