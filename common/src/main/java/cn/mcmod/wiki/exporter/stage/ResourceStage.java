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
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemFrameItem;
import net.minecraft.world.item.equipment.EquipmentAssets;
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
    private final JsonObject clientDefinitions = new JsonObject();
    private final JsonObject modelLightEmission = new JsonObject();
    private final Map<String, Integer> counts = new TreeMap<>();
    private static final ResourceLocation BLOCK_ATLAS = ResourceLocation.withDefaultNamespace("atlases/blocks.json");
    private final Map<ResourceLocation, List<ResourceLocation>> spriteSources = new TreeMap<>();
    private boolean atlasRead;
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
            var entry = items.next();
            ResourceLocation id = entry.getKey().location();
            enqueue(asset(id, "items/", ".json"), "registered_item_definition");
            if (entry.getValue() instanceof ItemFrameItem) {
                enqueue(asset(id, "blockstates/", ".json"), "item_frame_blockstate");
            }
            enqueue(asset(id, "models/item/", ".json"), "registered_item");
            try {
                var stack = entry.getValue().getDefaultInstance();
                var model = stack.get(DataComponents.ITEM_MODEL);
                if (model != null) enqueue(asset(model, "items/", ".json"), "item_model_component");
                var equipment = stack.get(DataComponents.EQUIPPABLE);
                if (equipment != null) equipment.assetId().ifPresent(key ->
                    enqueue(asset(key.location(), "equipment/", ".json"), "equipment_asset"));
            } catch (Throwable failure) {
                context.report().error(ID, id, failure);
            }
        } else if (!atlasRead) {
            atlasRead = true;
            readAtlas(context);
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
            String path = next.id.getPath();
            // These 1.21.4 inputs are not renderable model files in the server asset registry.
            // Retain the parsed definitions in the extensible resource index and still walk
            // every reference. Only actual, separately published files go in files[].
            if (path.endsWith(".json") && (path.startsWith("items/") || path.startsWith("equipment/")
                || path.startsWith("atlases/"))) {
                try (Reader reader = found.get().openAsReader()) {
                    JsonElement json = JsonParser.parseReader(reader);
                    clientDefinitions.add(next.id.toString(), json);
                    scanDefinition(next.id, json);
                }
                return;
            }
            Path target = ExportPaths.resourceFile(context.root(), "assets", next.id);
            ExportFiles.copy(target, found.get()::open);
            if (next.id.getPath().startsWith("models/") && next.id.getPath().endsWith(".json")) {
                JsonObject emission = normalizeModel(target);
                if (emission != null) modelLightEmission.add(next.id.toString(), emission);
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
    static JsonObject normalizeModel(Path target) throws IOException {
        String text = Files.readString(target, StandardCharsets.UTF_8);
        if (!text.contains("\"texture_size\"") && !text.contains("\"light_emission\"")) return null;
        JsonObject model = JsonParser.parseString(text).getAsJsonObject();
        // The current model projection has no light_emission field. Keep the
        // original per-element values keyed by model ID and zero-based ordinal.
        JsonObject emission = new JsonObject();
        if (model.has("elements") && model.get("elements").isJsonArray()) {
            int ordinal = 0;
            for (JsonElement element : model.getAsJsonArray("elements")) {
                if (element.isJsonObject()) {
                    JsonElement value = element.getAsJsonObject().remove("light_emission");
                    if (value != null) emission.add(Integer.toString(ordinal), value);
                }
                ordinal++;
            }
        }
        if (model.remove("texture_size") != null || emission.size() > 0) {
            cn.mcmod.wiki.exporter.util.JsonFiles.write(target, model);
        }
        return emission.size() == 0 ? null : emission;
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
        if (modelLightEmission.size() > 0) output.add("model_light_emission", modelLightEmission);
        if (clientDefinitions.size() > 0) {
            output.add("client_definitions", clientDefinitions);
            context.report().addCount(ID, "client_definitions", clientDefinitions.size());
        }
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
            if (entry.getValue() == EntityType.TRADER_LLAMA) {
                enqueue(asset(EquipmentAssets.TRADER_LLAMA.location(), "equipment/", ".json"), "entity_equipment");
            }
            entity = entry.getValue().create(context.minecraft().level, EntitySpawnReason.COMMAND);
            if (entity == null) {
                return;
            }
            var renderer = context.minecraft().getEntityRenderDispatcher().getRenderer(entity);
            if (entity instanceof LivingEntity living && renderer instanceof LivingEntityRenderer livingRenderer) {
                var state = (LivingEntityRenderState) livingRenderer.createRenderState();
                livingRenderer.extractRenderState(living, state, 0.0F);
                enqueue(livingRenderer.getTextureLocation(state), "default_entity_texture");
            } else {
                // Renderers for projectiles, boats and other non-living entities have
                // no shared getTextureLocation method in the 1.21.4 state pipeline.
                for (var reference : BlockEntityTextureResolver.rendererTextures(renderer)) {
                    if (reference.texture().getPath().endsWith(".png") || reference.atlas() != null) {
                        enqueue(textureFile(reference.texture()), "entity_renderer_texture");
                    }
                }
            }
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

    private void scanDefinition(ResourceLocation source, JsonElement json) {
        if (source.equals(BLOCK_ATLAS)) return; // Sprite dependencies were selected in readAtlas.
        if (source.getPath().startsWith("equipment/") && json.isJsonObject()) {
            scanEquipment(json.getAsJsonObject());
        } else {
            scanJson(json, null, false, source);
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
                    scanDefinition(source, JsonParser.parseReader(reader));
                }
            } else if (path.endsWith(".obj")) {
                for (String line : Files.readAllLines(copied, StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("mtllib")) {
                        for (String file : trimmed.substring(6).trim().split("\\s+")) {
                            if (file.startsWith("#")) break;
                            enqueueRelativeFile(source, file, "obj_material");
                        }
                    }
                }
            } else if (path.endsWith(".mtl")) {
                for (String line : Files.readAllLines(copied, StandardCharsets.UTF_8)) {
                    String trimmed = line.trim();
                    String[] words = trimmed.split("\\s+");
                    String key = words[0].toLowerCase(Locale.ROOT);
                    if (words.length > 1 && (key.startsWith("map_") || Set.of("bump", "disp", "norm", "decal").contains(key))) {
                        String file = words[words.length - 1];
                        if (!file.startsWith("#")) {
                            enqueueRelativeFile(source, file, "material_texture");
                            enqueueTexture(file, "", source.getNamespace(), "material_texture");
                        }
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

    /** Generated sprites such as armor trims have no PNG under their sprite ID.
     * Read the pack stack and retain only the sources needed by referenced sprites. */
    private void readAtlas(ExportContext context) {
        for (Resource resource : manager.getResourceStack(BLOCK_ATLAS)) {
            try (Reader reader = resource.openAsReader()) {
                for (JsonElement element : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("sources")) {
                    JsonObject source = element.getAsJsonObject();
                    String type = source.get("type").getAsString();
                    if (type.startsWith("minecraft:")) type = type.substring(10);
                    if ("paletted_permutations".equals(type)) {
                        var palette = ResourceLocation.parse(source.get("palette_key").getAsString());
                        String separator = source.has("separator") ? source.get("separator").getAsString() : "_";
                        for (JsonElement texture : source.getAsJsonArray("textures")) {
                            ResourceLocation base = ResourceLocation.parse(texture.getAsString());
                            source.getAsJsonObject("permutations").entrySet().forEach(color ->
                                spriteSources.put(base.withSuffix(separator + color.getKey()), List.of(
                                    base, palette, ResourceLocation.parse(color.getValue().getAsString()))));
                        }
                    } else if ("single".equals(type) && source.has("sprite")) {
                        spriteSources.put(ResourceLocation.parse(source.get("sprite").getAsString()),
                            List.of(ResourceLocation.parse(source.get("resource").getAsString())));
                    } else if ("unstitch".equals(type)) {
                        var image = ResourceLocation.parse(source.get("resource").getAsString());
                        source.getAsJsonArray("regions").forEach(region -> spriteSources.put(
                            ResourceLocation.parse(region.getAsJsonObject().get("sprite").getAsString()), List.of(image)));
                    }
                }
            } catch (Throwable failure) {
                context.report().error(ID, BLOCK_ATLAS, failure);
            }
        }
    }

    private void scanEquipment(JsonObject json) {
        if (!json.has("layers")) return;
        json.getAsJsonObject("layers").entrySet().forEach(layer -> {
            for (JsonElement element : layer.getValue().getAsJsonArray()) {
                JsonObject value = element.getAsJsonObject();
                if (value.has("texture")) {
                    enqueueTexture(value.get("texture").getAsString(), "entity/equipment/" + layer.getKey() + "/",
                        "minecraft", "equipment_texture");
                }
            }
        });
    }

    private void enqueueTexture(String name, String prefix, String namespace, String reason) {
        ResourceLocation id = parseLocation(name, namespace);
        if (id != null) enqueue(textureFile(id.withPrefix(prefix)), reason);
    }

    private void scanSpecial(JsonObject model) {
        if (!model.has("type") || !model.get("type").isJsonPrimitive()) return;
        String type = model.get("type").getAsString();
        if (type.startsWith("minecraft:")) type = type.substring(10);
        switch (type) {
            case "chest", "bed", "shulker_box", "standing_sign", "hanging_sign" -> {
                if (model.has("texture")) {
                    String folder = switch (type) {
                        case "shulker_box" -> "shulker";
                        case "standing_sign" -> "signs";
                        case "hanging_sign" -> "signs/hanging";
                        default -> type;
                    };
                    enqueueTexture(model.get("texture").getAsString(), "entity/" + folder + "/", "minecraft", "special_texture");
                }
            }
            case "head" -> {
                if (!model.has("kind")) return;
                String texture = switch (model.get("kind").getAsString()) {
                    case "skeleton" -> "skeleton/skeleton";
                    case "wither_skeleton" -> "skeleton/wither_skeleton";
                    case "zombie" -> "zombie/zombie";
                    case "creeper" -> "creeper/creeper";
                    case "piglin" -> "piglin/piglin";
                    case "dragon" -> "enderdragon/dragon";
                    default -> null;
                };
                if (texture != null) enqueueTexture(texture, "entity/", "minecraft", "special_texture");
            }
            case "decorated_pot" -> {
                enqueueTexture("decorated_pot_base", "entity/decorated_pot/", "minecraft", "special_texture");
                enqueueTexture("decorated_pot_side", "entity/decorated_pot/", "minecraft", "special_texture");
            }
            case "shield" -> {
                enqueueTexture("shield_base", "entity/", "minecraft", "special_texture");
                enqueueTexture("shield_base_nopattern", "entity/", "minecraft", "special_texture");
            }
            case "conduit" -> enqueueTexture("conduit/base", "entity/", "minecraft", "special_texture");
            case "banner" -> enqueueTexture("banner_base", "entity/", "minecraft", "special_texture");
            case "trident" -> enqueueTexture("trident", "entity/", "minecraft", "special_texture");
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
            if (source.getPath().startsWith("items/")) scanSpecial(element.getAsJsonObject());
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
        // Unqualified JSON resource locations use Minecraft's default namespace.
        // Some custom loaders also resolve against the source pack.
        if (!value.contains(":") && !source.getNamespace().equals("minecraft")
            && (inTextures || Set.of("model", "models", "base", "parent", "texture").contains(normalizedKey))) {
            scanJson(new com.google.gson.JsonPrimitive("minecraft:" + value), key, inTextures, source);
        }
        if (normalizedKey.equals("parent")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null && !id.getPath().equals("builtin/generated") && !id.getPath().equals("builtin/entity")) {
                enqueue(modelFile(id), "parent_model");
            }
        } else if (normalizedKey.equals("model") || normalizedKey.equals("base") || normalizedKey.equals("models")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null) {
                enqueue(modelOrCustomFile(id), "referenced_model");
            }
        } else if (inTextures || normalizedKey.equals("texture")) {
            ResourceLocation id = parseLocation(value, source.getNamespace());
            if (id != null) {
                enqueue(textureFile(id), "model_texture");
                List<ResourceLocation> sources = spriteSources.get(id);
                if (sources != null) {
                    enqueue(BLOCK_ATLAS, "generated_sprite_atlas");
                    sources.forEach(sprite -> enqueue(textureFile(sprite), "generated_sprite_source"));
                }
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
            String relative = Path.of(parent).resolve(explicit.getPath()).normalize().toString().replace('\\', '/');
            if (relative.startsWith("../") || relative.startsWith("/")) return;
            explicit = ResourceLocation.fromNamespaceAndPath(source.getNamespace(), relative);
        }
        enqueue(explicit, reason);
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
        if (id != null && !id.getPath().startsWith("/") && !id.getPath().contains("../")
            && queued.add(id.toString())) {
            pending.addLast(new PendingResource(id, reason));
        }
    }

    private static String kind(String path) {
        if (path.startsWith("blockstates/")) return "blockstate";
        if ((path.startsWith("models/") || path.startsWith("items/")) && path.endsWith(".json")) return "model";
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
