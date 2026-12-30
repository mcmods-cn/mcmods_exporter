package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportFiles;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Copies the transitive client-resource closure for registered content instead
 * of copying every texture in a namespace. Standard JSON models, composite
 * children, OBJ/MTL references and default entity textures are roots/edges.
 */
public final class ResourceStage implements ExportStage {
    public static final String ID = "resources";
    private final Deque<PendingResource> pending = new ArrayDeque<>();
    private final Set<String> queued = new TreeSet<>();
    private final Map<String, ExportedResource> exported = new TreeMap<>();
    private final JsonArray files = new JsonArray();
    private final Map<String, Integer> counts = new TreeMap<>();
    private ResourceManager manager;
    private Iterator<Map.Entry<ResourceKey<Block>, Block>> blocks;
    private Iterator<Map.Entry<ResourceKey<Item>, Item>> items;
    private Iterator<Map.Entry<ResourceKey<EntityType<?>>, EntityType<?>>> entities = Collections.emptyIterator();
    private Iterator<Map.Entry<ResourceKey<Block>, Block>> blockEntities = Collections.emptyIterator();
    private Iterator<ExportedResource> indexEntries;
    private int dependencyCount;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void start(ExportContext context) {
        var minecraft = context.minecraft();
        var selectedBlocks = prepare(context, minecraft.getResourceManager());
        if (minecraft.level != null) {
            entities = matchingEntries(context, BuiltInRegistries.ENTITY_TYPE).iterator();
        }
        blockEntities = selectedBlocks.stream().filter(entry -> entry.getValue() instanceof EntityBlock).iterator();
    }

    List<Map.Entry<ResourceKey<Block>, Block>> prepare(ExportContext context, ResourceManager manager) {
        this.manager = manager;
        var selectedBlocks = matchingEntries(context, BuiltInRegistries.BLOCK);
        blocks = selectedBlocks.iterator();
        items = matchingEntries(context, BuiltInRegistries.ITEM).iterator();
        return selectedBlocks;
    }

    private static <T> List<Map.Entry<ResourceKey<T>, T>> matchingEntries(ExportContext context, Registry<T> registry) {
        return registry.entrySet().stream()
            .filter(entry -> context.matches(entry.getKey().location()))
            .sorted(Comparator.comparing(entry -> entry.getKey().location().toString()))
            .toList();
    }

    @Override
    public StageResult step(ExportContext context) throws IOException {
        // Seed all roots before following dependencies, so deduplication keeps the first inclusion reason.
        if (blocks.hasNext()) {
            ResourceLocation id = blocks.next().getKey().location();
            enqueue(asset(id, "blockstates/", ".json"), "registered_block");
            enqueue(asset(id, "models/block/", ".json"), "registered_block_fallback_model");
        } else if (items.hasNext()) {
            enqueue(asset(items.next().getKey().location(), "models/item/", ".json"), "registered_item");
        } else if (entities.hasNext()) {
            enqueueDefaultEntityTexture(context, entities.next());
        } else if (blockEntities.hasNext()) {
            enqueueBlockEntityTextures(context, blockEntities.next());
        } else if (!pending.isEmpty()) {
            copyResource(context, pending.removeFirst());
        } else {
            if (indexEntries == null) {
                indexEntries = exported.values().iterator();
            }
            if (indexEntries.hasNext()) {
                appendIndexEntry(context, indexEntries.next());
            } else {
                writeIndex(context);
                return StageResult.DONE;
            }
        }
        return StageResult.MORE_WORK;
    }

    private void copyResource(ExportContext context, PendingResource next) {
        try {
            Optional<Resource> found = manager.getResource(next.id);
            if (found.isEmpty()) {
                context.report().addCount(ID, "missing_optional_dependencies", 1);
                return;
            }
            Path target = ExportPaths.resourceFile(context.root(), "assets", next.id);
            ExportFiles.copy(target, found.get()::open);
            if (next.id.getPath().startsWith("models/") && next.id.getPath().endsWith(".json")) {
                normalizeModel(target);
            }
            long size = Files.size(target);
            String kind = kind(next.id.getPath());
            exported.put(next.id.toString(), new ExportedResource(next.id, target, kind, next.reason, size));
            discoverDependencies(context, next.id, target);
        } catch (Throwable throwable) {
            context.report().error(ID, next.id, throwable);
        }
    }

    // Blockbench's root texture_size is editor metadata (including on vanilla heavy_core).
    // The server projects only render fields. Leave ordinary model bytes untouched.
    static void normalizeModel(Path target) throws IOException {
        String text = Files.readString(target, StandardCharsets.UTF_8);
        if (!text.contains("\"texture_size\"")) return;
        JsonObject model = JsonParser.parseString(text).getAsJsonObject();
        if (model.remove("texture_size") != null) {
            cn.mcmod.wiki.exporter.util.JsonFiles.write(target, model);
        }
    }

    private void appendIndexEntry(ExportContext context, ExportedResource resource) {
        JsonObject json = new JsonObject();
        json.addProperty("kind", resource.kind);
        json.addProperty("id", resource.id.toString());
        json.addProperty("path", context.root().relativize(resource.path).toString().replace('\\', '/'));
        json.addProperty("size_bytes", resource.size);
        boolean selected = context.matches(resource.id);
        json.addProperty("selected_namespace", selected);
        json.addProperty("inclusion_reason", resource.reason);
        if (!selected) {
            dependencyCount++;
        }
        counts.merge(resource.kind, 1, Integer::sum);
        files.add(json);
    }

    private void writeIndex(ExportContext context) throws IOException {
        JsonObject output = new JsonObject();
        output.addProperty("schema_version", "mcmods-resources/v2");
        output.addProperty("selection", "registered_content_dependency_closure");
        output.addProperty("asset_count", files.size());
        output.addProperty("dependency_count", dependencyCount);
        JsonObject countsJson = new JsonObject();
        counts.forEach(countsJson::addProperty);
        output.add("counts_by_kind", countsJson);
        output.add("files", files);
        context.writeJson("resources/index.json", output);
        context.report().addCount(ID, "assets", files.size());
        context.report().addCount(ID, "external_dependencies", dependencyCount);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void enqueueDefaultEntityTexture(
        ExportContext context,
        Map.Entry<ResourceKey<EntityType<?>>, EntityType<?>> entry
    ) {
        Entity entity = null;
        try {
            entity = entry.getValue().create(context.minecraft().level);
            if (entity == null) {
                return;
            }
            net.minecraft.client.renderer.entity.EntityRenderer renderer =
                context.minecraft().getEntityRenderDispatcher().getRenderer(entity);
            enqueue(renderer.getTextureLocation(entity), "default_entity_texture");
        } catch (Throwable throwable) {
            context.report().error(ID, entry.getKey().location() + ":entity_texture", throwable);
        } finally {
            if (entity != null) {
                entity.discard();
            }
        }
    }

    private void enqueueBlockEntityTextures(
        ExportContext context,
        Map.Entry<ResourceKey<Block>, Block> entry
    ) {
        EntityBlock block = (EntityBlock) entry.getValue();
        try {
            BlockEntity blockEntity = block.newBlockEntity(net.minecraft.core.BlockPos.ZERO, entry.getValue().defaultBlockState());
            if (blockEntity == null) {
                return;
            }
            net.minecraft.client.renderer.blockentity.BlockEntityRenderer<?> renderer =
                context.minecraft().getBlockEntityRenderDispatcher().getRenderer(blockEntity);
            for (BlockEntityTextureResolver.TextureReference reference :
                BlockEntityTextureResolver.resolve(blockEntity, renderer)) {
                ResourceLocation file = textureFile(reference.texture());
                if (manager.getResource(file).isPresent()) {
                    enqueue(file, "block_entity_texture");
                }
            }
        } catch (Throwable throwable) {
            context.report().error(ID, entry.getKey().location() + ":block_entity_texture", throwable);
        }
    }

    private void discoverDependencies(
        ExportContext context,
        ResourceLocation source,
        Path copied
    ) {
        String path = source.getPath().toLowerCase(Locale.ROOT);
        try {
            if (path.endsWith(".json")) {
                try (Reader reader = Files.newBufferedReader(copied, StandardCharsets.UTF_8)) {
                    JsonElement json = JsonParser.parseReader(reader);
                    scanJson(json, null, false, source);
                }
            } else if (path.endsWith(".obj")) {
                for (String line : Files.readAllLines(copied, StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("mtllib ")) {
                        enqueueRelativeFile(source, trimmed.substring(7).trim(), "obj_material");
                    }
                }
            } else if (path.endsWith(".mtl")) {
                for (String line : Files.readAllLines(copied, StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    if (trimmed.toLowerCase(Locale.ROOT).startsWith("map_kd ")) {
                        enqueueRelativeFile(source, trimmed.substring(7).trim(), "material_texture");
                    }
                }
            }
        } catch (Throwable throwable) {
            context.report().error(ID, source + ":dependency_scan", throwable);
        }
        if (path.endsWith(".png")) {
            ResourceLocation metadata = ResourceLocation.fromNamespaceAndPath(source.getNamespace(), source.getPath() + ".mcmeta");
            if (manager.getResource(metadata).isPresent()) {
                enqueue(metadata, "texture_metadata");
            }
        }
    }

    private void scanJson(
        JsonElement element,
        String key,
        boolean inTextures,
        ResourceLocation source
    ) {
        if (element == null || element.isJsonNull()) {
            return;
        }
        if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(child -> scanJson(child, key, inTextures, source));
            return;
        }
        if (element.isJsonObject()) {
            element.getAsJsonObject().entrySet().forEach(entry -> scanJson(
                entry.getValue(),
                entry.getKey(),
                inTextures || entry.getKey().equals("textures"),
                source
            ));
            return;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            return;
        }
        String value = element.getAsString().trim();
        if (value.isBlank() || value.startsWith("#")) {
            return;
        }
        String normalizedKey = key == null ? "" : key.toLowerCase(Locale.ROOT);
        if (normalizedKey.equals("parent")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null && !id.getPath().equals("builtin/generated") && !id.getPath().equals("builtin/entity")) {
                enqueue(modelFile(id), "parent_model");
            }
        } else if (normalizedKey.equals("model")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null) {
                enqueue(modelOrCustomFile(id), "referenced_model");
            }
        } else if (inTextures || normalizedKey.equals("texture")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null) {
                enqueue(textureFile(id), "model_texture");
            }
        }
        if (value.endsWith(".obj") || value.endsWith(".mtl") || value.endsWith(".png")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null) {
                enqueue(normalizeExplicitFile(id), "custom_loader_resource");
            }
        }
    }

    private void enqueueRelativeFile(
        ResourceLocation source,
        String value,
        String reason
    ) {
        ResourceLocation explicit = parseLocation(value.replace('\\', '/'), source.getNamespace());
        if (explicit == null) {
            return;
        }
        if (!value.contains(":")) {
            String parent = source.getPath().contains("/")
                ? source.getPath().substring(0, source.getPath().lastIndexOf('/') + 1)
                : "";
            explicit = ResourceLocation.fromNamespaceAndPath(source.getNamespace(), parent + explicit.getPath());
        }
        enqueue(normalizeExplicitFile(explicit), reason);
    }

    private static ResourceLocation asset(ResourceLocation id, String prefix, String suffix) {
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), prefix + id.getPath() + suffix);
    }

    private static ResourceLocation modelFile(ResourceLocation id) {
        String path = id.getPath();
        if (!path.startsWith("models/")) {
            path = "models/" + path;
        }
        if (!path.endsWith(".json")) {
            path += ".json";
        }
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), path);
    }

    private static ResourceLocation modelOrCustomFile(ResourceLocation id) {
        String lower = id.getPath().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".obj") || lower.endsWith(".mtl") || lower.endsWith(".json")) {
            return normalizeExplicitFile(id.getPath().startsWith("models/") ? id : ResourceLocation.fromNamespaceAndPath(id.getNamespace(), "models/" + id.getPath()));
        }
        return modelFile(id);
    }

    private static ResourceLocation textureFile(ResourceLocation id) {
        String path = id.getPath();
        if (!path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        if (!path.endsWith(".png")) {
            path += ".png";
        }
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), path);
    }

    private static ResourceLocation normalizeExplicitFile(ResourceLocation id) {
        String path = id.getPath();
        if (path.endsWith(".png") && !path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        return ResourceLocation.fromNamespaceAndPath(id.getNamespace(), path);
    }

    private static ResourceLocation parseLocation(String value, String fallbackNamespace) {
        try {
            return value.contains(":") ? ResourceLocation.parse(value) : ResourceLocation.fromNamespaceAndPath(fallbackNamespace, value);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void enqueue(ResourceLocation id, String reason) {
        if (id != null && queued.add(id.toString())) {
            pending.addLast(new PendingResource(id, reason));
        }
    }

    private static String kind(String path) {
        if (path.startsWith("blockstates/")) return "blockstate";
        if (path.startsWith("models/") && path.endsWith(".json")) return "model";
        if (path.endsWith(".obj")) return "obj";
        if (path.endsWith(".mtl")) return "material";
        if (path.endsWith(".png")) return "texture";
        if (path.endsWith(".mcmeta")) return "texture_metadata";
        return "resource";
    }

    private record PendingResource(ResourceLocation id, String reason) {
    }

    private record ExportedResource(ResourceLocation id, Path path, String kind, String reason, long size) {
    }
}
