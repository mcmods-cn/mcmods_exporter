package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryWriteOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.ConfiguredStructureFeature;
import net.minecraft.world.level.levelgen.surfacebuilders.ConfiguredSurfaceBuilder;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

// Frozen registry data belongs to the current world. Each step visits at most
// one key and shares its encoded JSON between the catalog and dependency lookup.
final class WorldgenRegistryDefinitions {
    final Map<String, Map<String, JsonElement>> selected = new TreeMap<>();
    final Map<String, Map<String, JsonElement>> dependencies = new TreeMap<>();

    // RegistryAccess.RegistryData is private in 1.16. Pair each dynamic registry
    // with the same direct (non-supplier) codec used for world saves.
    static final class Definition<T> {
        final ResourceKey<? extends Registry<T>> key;
        final Codec<T> codec;

        Definition(ResourceKey<? extends Registry<T>> key, Codec<T> codec) {
            this.key = key;
            this.codec = codec;
        }
    }

    static List<Definition<?>> types() {
        return Arrays.asList(
            new Definition<>(Registry.DIMENSION_TYPE_REGISTRY, DimensionType.DIRECT_CODEC),
            new Definition<>(Registry.NOISE_GENERATOR_SETTINGS_REGISTRY, NoiseGeneratorSettings.DIRECT_CODEC),
            new Definition<>(Registry.CONFIGURED_SURFACE_BUILDER_REGISTRY, ConfiguredSurfaceBuilder.DIRECT_CODEC),
            new Definition<>(Registry.CONFIGURED_CARVER_REGISTRY, ConfiguredWorldCarver.DIRECT_CODEC),
            new Definition<>(Registry.CONFIGURED_FEATURE_REGISTRY, ConfiguredFeature.DIRECT_CODEC),
            new Definition<>(Registry.CONFIGURED_STRUCTURE_FEATURE_REGISTRY, ConfiguredStructureFeature.DIRECT_CODEC),
            new Definition<>(Registry.BIOME_REGISTRY, Biome.DIRECT_CODEC)
        );
    }

    private final RegistryAccess access;
    private final RegistryWriteOps<JsonElement> ops;
    private final Iterator<Definition<?>> types;
    private final Set<String> dependencyTypes;
    private Iterator<ResourceLocation> keys = Collections.emptyIterator();
    private Consumer<ResourceLocation> encode;

    WorldgenRegistryDefinitions(RegistryAccess access, Iterator<Definition<?>> types, Set<String> dependencyTypes) {
        this.access = access;
        this.ops = RegistryWriteOps.create(JsonOps.INSTANCE, access);
        this.types = types;
        this.dependencyTypes = dependencyTypes;
    }

    boolean finishedAfterStep(ExportContext context) {
        if (keys.hasNext()) {
            encode.accept(keys.next());
            return false;
        }
        if (!types.hasNext()) {
            return true;
        }
        select(context, types.next());
        return false;
    }

    private <T> void select(ExportContext context, Definition<T> type) {
        Registry<T> registry = access.registry(type.key).orElse(null);
        if (registry != null) select(context, registry, type.codec);
    }

    <T> void select(ExportContext context, Registry<T> registry, Codec<T> codec) {
        String registryId = registry.key().location().toString();
        boolean resolveDependencies = dependencyTypes.contains(registryId);
        keys = registry.keySet().iterator();
        encode = id -> {
            boolean inScope = context.matches(id);
            if (!inScope && !resolveDependencies) {
                return;
            }
            T value = registry.get(id);
            if (value == null) {
                return;
            }
            String subject = "runtime_definition:" + registryId + "/" + id;
            try {
                DataResult<JsonElement> result = codec.encodeStart(ops, value);
                // DataResult may contain usable partial JSON. Keep the producer's
                // existing resultOrPartial behavior and record only missing values.
                Optional<JsonElement> json = result.resultOrPartial(ignored -> {});
                if (!json.isPresent()) {
                    context.report().error(WorldgenDataStage.ID, subject, new IllegalStateException("Missing registry definition"));
                    return;
                }
                if (inScope) {
                    selected.computeIfAbsent(registryId, ignored -> new TreeMap<>()).put(id.toString(), json.get());
                }
                if (resolveDependencies) {
                    dependencies.computeIfAbsent(registryId, ignored -> new TreeMap<>()).put(id.toString(), json.get());
                }
            } catch (RuntimeException | LinkageError failure) {
                context.report().error(WorldgenDataStage.ID, subject, failure);
            }
        };
    }
}
