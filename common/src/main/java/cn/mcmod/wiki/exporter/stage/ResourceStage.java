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
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraft.entity.Entity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.client.renderer.ItemModelMesher;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraftforge.client.ItemModelMesherForge;

import java.io.FileNotFoundException;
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
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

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
    private IResourceManager manager;
    private Iterator<ResourceLocation> items, blocks;
    private Iterator<ResourceLocation> entities = Collections.emptyIterator();
    private Iterator<ExportedResource> indexEntries;
    private int dependencyCount;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void start(ExportContext context) {
        prepare(context.minecraft().getResourceManager(),
            RegistryDataStage.selected(context, ForgeRegistries.BLOCKS.getKeys()),
            RegistryDataStage.selected(context, ForgeRegistries.ITEMS.getKeys()));
        entities = RegistryDataStage.selected(context, ForgeRegistries.ENTITIES.getKeys()).iterator();
    }

    private void enqueueTileTextures(ExportContext context, ResourceLocation id) {
        ContentAssociationStage.tiles(context, id, (blockId, tile) -> {
            Object renderer = net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher.instance.getRenderer(tile);
            if (renderer != null) BlockEntityTextureResolver.textures(renderer).forEach(tex -> enqueue(tex, "block_entity_texture"));
        });
    }

    void prepare(IResourceManager manager, List<ResourceLocation> blockIds, List<ResourceLocation> itemIds) {
        this.manager = manager;
        blocks = blockIds.iterator();
        items = itemIds.iterator();
    }

    @Override
    public StageResult step(ExportContext context) throws IOException {
        // Seed all roots before following dependencies, so deduplication keeps the first inclusion reason.
        if (blocks.hasNext()) {
            ResourceLocation id = blocks.next();
            if (context.minecraft() != null) enqueueTileTextures(context, id);
            enqueue(asset(id, "blockstates/", ".json"), "registered_block");
            enqueue(asset(id, "models/block/", ".json"), "registered_block_fallback_model");
        } else if (items.hasNext()) {
            ResourceLocation id = items.next();
            enqueue(asset(id, "models/item/", ".json"), "registered_item");
            if (context.minecraft() != null) enqueueItemModels(context, id);
        } else if (entities.hasNext()) {
            enqueueDefaultEntityTexture(context, entities.next());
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

    private void enqueueItemModels(ExportContext context, ResourceLocation id) {
        if (context.minecraft().getRenderItem() == null) return;
        ItemModelMesher mesher = context.minecraft().getRenderItem().getItemModelMesher();
        if (!(mesher instanceof ItemModelMesherForge)) return;
        Item item = ForgeRegistries.ITEMS.getValue(id);
        for (ItemStack stack : context.stacks().variants(item).values()) {
            if (stack.isEmpty()) continue;
            try {
                ModelResourceLocation model = ((ItemModelMesherForge) mesher).getLocation(stack);
                if (model == null || "builtin/missing".equals(model.getPath())) continue;
                ResourceLocation key = new ResourceLocation(model.getNamespace(), model.getPath());
                enqueue(asset(key, "models/item/", ".json"), "registered_item_variant");
                enqueue(asset(key, "blockstates/", ".json"), "registered_item_variant");
                if (key.getPath().startsWith("block/") || key.getPath().startsWith("item/")) {
                    enqueue(modelOrCustomFile(key), "registered_item_variant");
                }
            } catch (Throwable failure) { context.report().error(ID, id, failure); }
        }
    }

    private void copyResource(ExportContext context, PendingResource next) {
        try {
            if ("default_entity_texture".equals(next.reason) && next.id.getPath().startsWith("textures/entity/mcmods_exporter/")) {
                Path generated = ExportPaths.resourceFile(context.root(), "assets", next.id);
                if (Files.isRegularFile(generated)) {
                    exported.put(next.id.toString(), new ExportedResource(next.id, generated, "texture", next.reason, Files.size(generated)));
                    return;
                }
            }
            IResource found;
            try {
                found = manager.getResource(next.id);
            } catch (FileNotFoundException missing) {
                context.report().addCount(ID, "missing_optional_dependencies", 1);
                return;
            }
            Path target;
            try (IResource closeable = found) {
                target = ExportPaths.resourceFile(context.root(), "assets", next.id);
                ExportFiles.copy(target, found::getInputStream);
            }
            long size = Files.size(target);
            String kind = kind(next.id.getPath());
            exported.put(next.id.toString(), new ExportedResource(next.id, target, kind, next.reason, size));
            discoverDependencies(context, next.id, target);
        } catch (Throwable throwable) {
            context.report().error(ID, next.id, throwable);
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

    private void enqueueDefaultEntityTexture(ExportContext context, ResourceLocation id) {
        try {
            Entity entity = ForgeRegistries.ENTITIES.getValue(id).newInstance(context.minecraft().world);
            enqueue(EntityModelStage.texture(context, entity), "default_entity_texture");
        } catch (Throwable failure) { context.report().error(ID, id, failure); }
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
                    JsonElement json = new JsonParser().parse(reader);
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
            ResourceLocation metadata = new ResourceLocation(source.getNamespace(), source.getPath() + ".mcmeta");
            enqueue(metadata, "texture_metadata");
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
        if (value.trim().isEmpty() || value.startsWith("#")) {
            return;
        }
        String normalizedKey = key == null ? "" : key.toLowerCase(Locale.ROOT);
        if (normalizedKey.equals("parent")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null && !id.getPath().equals("builtin/generated") && !id.getPath().equals("builtin/entity")) {
                enqueue(modelFile(id), "parent_model");
                if (!value.contains(":")) enqueue(modelFile(new ResourceLocation(value)), "parent_model");
            }
        } else if (normalizedKey.equals("model")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null) {
                enqueue(modelOrCustomFile(id), "referenced_model");
                if (source.getPath().startsWith("blockstates/") && !id.getPath().startsWith("block/")) {
                    enqueue(modelOrCustomFile(new ResourceLocation(id.getNamespace(), "block/" + id.getPath())), "referenced_model");
                }
            }
        } else if (inTextures || normalizedKey.equals("texture")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null) {
                enqueue(textureFile(id), "model_texture");
                if (!value.contains(":")) enqueue(textureFile(new ResourceLocation(value)), "model_texture");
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
            explicit = new ResourceLocation(source.getNamespace(), parent + explicit.getPath());
        }
        enqueue(normalizeExplicitFile(explicit), reason);
    }

    private static ResourceLocation asset(ResourceLocation id, String prefix, String suffix) {
        return new ResourceLocation(id.getNamespace(), prefix + id.getPath() + suffix);
    }

    private static ResourceLocation modelFile(ResourceLocation id) {
        String path = id.getPath();
        if (!path.startsWith("models/")) {
            path = "models/" + path;
        }
        if (!path.endsWith(".json")) {
            path += ".json";
        }
        return new ResourceLocation(id.getNamespace(), path);
    }

    private static ResourceLocation modelOrCustomFile(ResourceLocation id) {
        String lower = id.getPath().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".obj") || lower.endsWith(".mtl") || lower.endsWith(".json")) {
            return normalizeExplicitFile(id.getPath().startsWith("models/") ? id : new ResourceLocation(id.getNamespace(), "models/" + id.getPath()));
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
        return new ResourceLocation(id.getNamespace(), path);
    }

    private static ResourceLocation normalizeExplicitFile(ResourceLocation id) {
        String path = id.getPath();
        if (path.endsWith(".png") && !path.startsWith("textures/")) {
            path = "textures/" + path;
        }
        return new ResourceLocation(id.getNamespace(), path);
    }

    private static ResourceLocation parseLocation(String value, String fallbackNamespace) {
        try {
            return value.contains(":") ? new ResourceLocation(value) : new ResourceLocation(fallbackNamespace, value);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void enqueue(ResourceLocation id, String reason) {
        if (id != null && id.getNamespace().matches("[a-z0-9_-][a-z0-9_.-]*") &&
            id.getPath().matches("[a-z0-9_./-]+") && !java.util.Arrays.asList(id.getPath().split("/")).contains("..")
            && queued.add(id.toString())) {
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

    private static final class PendingResource {
        private final ResourceLocation id;
        private final String reason;

        private PendingResource(ResourceLocation id, String reason) {
            this.id = id;
            this.reason = reason;
        }

        public ResourceLocation id() { return id; }
        public String reason() { return reason; }
    }

    private static final class ExportedResource {
        private final ResourceLocation id;
        private final Path path;
        private final String kind;
        private final String reason;
        private final long size;

        private ExportedResource(ResourceLocation id, Path path, String kind, String reason, long size) {
            this.id = id;
            this.path = path;
            this.kind = kind;
            this.reason = reason;
            this.size = size;
        }

        public ResourceLocation id() { return id; }
        public Path path() { return path; }
        public String kind() { return kind; }
        public String reason() { return reason; }
        public long size() { return size; }
    }
}
