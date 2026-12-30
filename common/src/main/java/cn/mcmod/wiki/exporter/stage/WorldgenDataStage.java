package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.*;
import cn.mcmod.wiki.exporter.util.*;
import com.google.gson.*;
import net.minecraft.client.resources.IResource;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.DimensionType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.structure.MapGenStructureIO;
import net.minecraft.world.storage.loot.*;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static cn.mcmod.wiki.exporter.util.JsonFiles.copyTree;

/** Runtime registries available before datapacks. Resolve nested loot tables once, including external dependencies. */
public final class WorldgenDataStage implements ExportStage {
    public static final String ID = "worldgen_data";
    private final Map<String, Set<ResourceLocation>> registries = new TreeMap<>();
    private final Set<ResourceLocation> pending = new TreeSet<>();
    private final Map<String,JsonObject> definitions = new TreeMap<>();
    private final Map<ResourceLocation,JsonObject> tables = new TreeMap<>();
    private final JsonArray files = new JsonArray();
    private final JsonArray externalFiles = new JsonArray();
    private LootTableManager manager;
    @Override public String id() { return ID; }

    @Override public void start(ExportContext context) throws Exception {
        biomes(context);
        dimensions(context);
        structures(context);
        generation(context);
        JsonArray rows = new JsonArray();
        int count = 0;
        for (Map.Entry<String, Set<ResourceLocation>> entry : registries.entrySet()) {
            JsonObject row = new JsonObject();
            row.addProperty("registry", entry.getKey());
            JsonArray values = new JsonArray();
            entry.getValue().forEach(id -> values.add(id.toString()));
            row.addProperty("count", values.size());
            row.add("entries", values);
            rows.add(row);
            count += values.size();
        }
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-worldgen-registries/v1");
        index.addProperty("registry_count", rows.size());
        index.addProperty("entry_count", count);
        index.add("registries", rows);
        context.writeJson("worldgen/registries.json", index);

        IntegratedServer server = context.minecraft().getIntegratedServer();
        if (server != null && server.getWorld(0) != null) manager = server.getWorld(0).getLootTableManager();
        LootTableList.getAll().stream().filter(context::matches).forEach(pending::add);
    }

    private JsonObject registered(String type, ResourceLocation id) {
        registries.computeIfAbsent(type, key -> new TreeSet<>()).add(id);
        JsonObject result = baseId(id);
        result.addProperty("runtime_registered", true);
        return result;
    }

    private void biomes(ExportContext context) throws Exception {
        JsonArray biomes = new JsonArray(), spawns = new JsonArray();
        int total = 0;
        for (ResourceLocation id : new TreeSet<>(ForgeRegistries.BIOMES.getKeys())) {
            try {
                Biome biome = ForgeRegistries.BIOMES.getValue(id);
                boolean selected = context.matches(id);
                if (selected) {
                    JsonObject row = registered("minecraft:worldgen/biome", id);
                    row.addProperty("name", biome.getBiomeName());
                    row.addProperty("temperature", biome.getDefaultTemperature());
                    row.addProperty("downfall", biome.getRainfall());
                    row.addProperty("depth", biome.getBaseHeight());
                    row.addProperty("scale", biome.getHeightVariation());
                    row.addProperty("water_color", biome.getWaterColor());
                    biomes.add(row);
                }
                JsonArray entries = new JsonArray();
                for (EnumCreatureType category : EnumCreatureType.values()) {
                    for (Biome.SpawnListEntry spawn : biome.getSpawnableList(category)) {
                        ResourceLocation entity = EntityList.getKey(spawn.entityClass);
                        if (entity == null || !selected && !context.matches(entity) || spawn.itemWeight < 1) continue;
                        JsonObject row = new JsonObject();
                        row.addProperty("entity", entity.toString());
                        row.addProperty("category", category.name().toLowerCase(Locale.ROOT));
                        row.addProperty("weight", spawn.itemWeight);
                        row.addProperty("min_count", spawn.minGroupCount);
                        row.addProperty("max_count", spawn.maxGroupCount);
                        entries.add(row);
                    }
                }
                if (!selected && entries.size() == 0) continue;
                JsonObject group = baseId(id);
                group.addProperty("selected_namespace", selected);
                group.addProperty("inclusion_reason", selected ? "target_biome" : "contains_target_entity_spawn");
                group.addProperty("spawn_count", entries.size());
                group.add("spawns", entries);
                total += entries.size();
                spawns.add(group);
            } catch (Throwable failure) { context.report().error(ID, id, failure); }
        }
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-biomes/v1");
        index.addProperty("count", biomes.size());
        index.add("biomes", biomes);
        context.writeJson("worldgen/biomes.json", index);
        JsonObject spawnIndex = new JsonObject();
        spawnIndex.addProperty("schema_version", "mcmods-entity-spawns/v1");
        spawnIndex.addProperty("source", "runtime_biome_registry");
        spawnIndex.addProperty("spawn_count", total);
        spawnIndex.addProperty("biome_count", spawns.size());
        spawnIndex.add("biomes", spawns);
        context.writeJson("worldgen/entity_spawns.json", spawnIndex);
        context.report().addCount(ID, "spawns", total);
    }

    private void dimensions(ExportContext context) throws Exception {
        JsonArray dimensions = new JsonArray(), types = new JsonArray();
        Set<DimensionType> seen = new HashSet<>();
        for (int number : new TreeSet<>(Arrays.asList(DimensionManager.getStaticDimensionIDs()))) {
            try {
                DimensionType type = DimensionManager.getProviderType(number);
                String name = type.getName();
                ResourceLocation typeId = WorldgenRegistryDefinitions.dimension(name, type.getId());
                if (!context.matches(typeId)) continue;
                ResourceLocation id = number == type.getId() ? typeId :
                    new ResourceLocation(typeId.getNamespace(), typeId.getPath() + "/" + number);
                JsonObject row = registered("minecraft:dimension", id);
                row.addProperty("dimension_type", typeId.toString());
                row.addProperty("numeric_id", number);
                dimensions.add(row);
                if (seen.add(type)) {
                    JsonObject descriptor = registered("minecraft:dimension_type", typeId);
                    descriptor.addProperty("name", name);
                    descriptor.addProperty("numeric_id", type.getId());
                    descriptor.addProperty("suffix", type.getSuffix());
                    types.add(descriptor);
                }
            } catch (Throwable failure) { context.report().error(ID, "dimension", failure); }
        }
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-dimensions/v1");
        index.addProperty("dimension_count", dimensions.size());
        index.addProperty("dimension_type_count", types.size());
        index.add("dimensions", dimensions);
        index.add("dimension_types", types);
        context.writeJson("worldgen/dimensions.json", index);
    }

    private void structures(ExportContext context) throws Exception {
        Map<String,Class<?>> starts = ClassicAccess.field(MapGenStructureIO.class, "startNameToClassMap", "field_143040_a");
        JsonArray structures = new JsonArray();
        if (starts != null) for (String name : new TreeSet<>(starts.keySet())) {
            ResourceLocation id = WorldgenRegistryDefinitions.named(name,
                starts.get(name).getName().startsWith("net.minecraft.") ? "minecraft" : "forge");
            if (!context.matches(id)) continue;
            JsonObject row = registered("minecraft:worldgen/structure", id);
            row.addProperty("structure_id", id.toString());
            row.addProperty("catalog_kind", "top_level_structure");
            row.addProperty("internal_templates_exported", false);
            row.add("structure_set_ids", new JsonArray());
            row.add("structure_set_references", new JsonArray());
            structures.add(row);
        }
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-structures/v2");
        index.addProperty("export_mode", "catalog_only");
        index.addProperty("count", structures.size());
        index.addProperty("definition_count", 0);
        index.addProperty("structure_set_reference_count", 0);
        index.addProperty("internal_templates_exported", false);
        index.addProperty("omitted_internal_template_count", 0);
        index.add("structures", structures);
        context.writeJson("worldgen/structures.json", index);
    }

    private void generation(ExportContext context) throws Exception {
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-natural-generation/v2");
        index.addProperty("export_mode", "normalized_catalog");
        index.addProperty("available", false);
        index.add("counts_by_category", new JsonObject());
        index.add("technical_registry_categories_omitted_from_catalog", new JsonArray());
        for (String key : Arrays.asList("entry", "placed_feature", "configured_carver", "complete", "partial",
            "consumed_biome_modifier", "unreferenced_configured_feature", "technical_registry_category")) {
            index.addProperty(key + "_count", 0);
        }
        index.add("entries", new JsonArray());
        context.writeJson("worldgen/natural_generation.json", index);
    }

    @Override public StageResult step(ExportContext context) throws Exception {
        if (!pending.isEmpty()) {
            ResourceLocation id = pending.iterator().next();
            pending.remove(id);
            if (!tables.containsKey(id)) {
                try { load(context, id); }
                catch (Throwable failure) { context.report().error(ID, id, failure); }
            }
            return StageResult.MORE_WORK;
        }
        JsonObject fileIndex = new JsonObject();
        fileIndex.addProperty("schema_version", "mcmods-worldgen-files/v1");
        fileIndex.addProperty("resource_source", manager == null ? "installed_mod_fallback" : "integrated_server_resource_stack");
        fileIndex.addProperty("remote_server_data_complete", false);
        fileIndex.addProperty("count", files.size());
        fileIndex.add("files", files);
        if (externalFiles.size() != 0) fileIndex.add("external_files", externalFiles);
        context.writeJson("worldgen/data_files.json", fileIndex);
        JsonArray rows = new JsonArray();
        Map<String,Integer> categories = new TreeMap<>();
        int dependencies = 0, pools = 0, publishedDefinitions = 0;
        for (Map.Entry<ResourceLocation,JsonObject> entry : tables.entrySet()) {
            JsonObject row = entry.getValue();
            // External definitions still resolve nested loot, but have no import revision.
            if (!context.matches(entry.getKey())) {
                dependencies++;
                continue;
            }
            categories.merge(lootTableCategory(entry.getKey()), 1, Integer::sum);
            JsonObject definition = definitions.get(entry.getKey().toString());
            if (definition != null) {
                publishedDefinitions++;
                addLootSummary(row, definition, definitions);
                pools += row.getAsJsonArray("pools").size();
            }
            rows.add(row);
        }
        JsonObject index = new JsonObject();
        index.addProperty("schema_version", "mcmods-loot-tables/v2");
        index.addProperty("count", rows.size());
        index.addProperty("dependency_count", dependencies);
        index.addProperty("predicate_count", 0);
        index.addProperty("item_modifier_count", 0);
        JsonObject counts = new JsonObject();
        categories.forEach(counts::addProperty);
        index.add("counts_by_category", counts);
        index.add("loot_tables", rows);
        index.add("predicates", new JsonArray());
        index.add("item_modifiers", new JsonArray());
        index.addProperty("pools_format", "mcmods-normalized-loot-pools/v1");
        index.addProperty("definition_count", publishedDefinitions);
        index.addProperty("definition_missing_count", rows.size() - publishedDefinitions);
        index.addProperty("normalized_pool_count", pools);
        context.writeJson("worldgen/loot_tables.json", index);
        context.report().addCount(ID, "loot_tables", rows.size());
        return StageResult.DONE;
    }

    private void load(ExportContext context, ResourceLocation id) throws Exception {
        JsonObject row = baseId(id);
        tables.put(id, row);
        row.addProperty("category", lootTableCategory(id));
        row.addProperty("selected_namespace", context.matches(id));
        row.addProperty("inclusion_reason", context.matches(id) ? "target_namespace" : "external_namespace");
        row.addProperty("runtime_loaded", false);
        row.addProperty("definition_available", false);
        JsonObject definition = null;
        if (manager != null) {
            try {
                LootTable table = manager.getLootTableFromLocation(id);
                if (table != LootTable.EMPTY_LOOT_TABLE) {
                    row.addProperty("runtime_loaded", true);
                    Gson gson = ClassicAccess.field(LootTableManager.class, "GSON_INSTANCE", "field_186526_b");
                    if (gson != null) definition = gson.toJsonTree(table, LootTable.class).getAsJsonObject();
                }
            } catch (Throwable failure) { context.report().error(ID, id, failure); }
        }
        ResourceLocation source = new ResourceLocation(id.getNamespace(), "loot_tables/" + id.getPath() + ".json");
        if (definition == null) {
            try (IResource resource = context.minecraft().getResourceManager().getResource(source);
                 Reader reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
                definition = new JsonParser().parse(reader).getAsJsonObject();
            } catch (FileNotFoundException ignored) { return; }
        }
        Path target = ExportPaths.resourceFile(context.root(), "data", source);
        JsonFiles.write(target, definition);
        String path = exportPath(context, target);
        JsonObject file = new JsonObject();
        file.addProperty("kind", "loot_table");
        file.addProperty("resource_id", source.toString());
        file.addProperty("object_id", id.toString());
        file.addProperty("path", path);
        file.addProperty("size_bytes", Files.size(target));
        (context.matches(source) ? files : externalFiles).add(file);
        row.addProperty("definition_available", true);
        row.addProperty("data_path", path);
        row.add("definition", definition);
        definitions.put(id.toString(), definition);
        collectReferencedLootTables(definition, pending);
    }

    private static JsonArray stringArray(Iterable<String> values) {
        JsonArray result = new JsonArray();
        values.forEach(result::add);
        return result;
    }
    private static String idPath(String id) {
        if (id == null) {
            return "";
        }
        int separator = id.indexOf(':');
        return separator >= 0 ? id.substring(separator + 1) : id;
    }

    private static String stringValue(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
            ? element.getAsString()
            : null;
    }

    static String lootTableCategory(ResourceLocation id) {
        String path = id.getPath();
        if (path.equals("gameplay/fishing") || path.startsWith("gameplay/fishing/")) {
            return "fishing";
        }
        String prefix = path.contains("/") ? path.substring(0, path.indexOf('/')) : path;
        switch (prefix) {
            case "blocks": return "block";
            case "chests": return "chest";
            case "entities": return "entity";
            default: return prefix.trim().isEmpty() ? "custom" : prefix;
        }
    }

    private static void addLootSummary(
        JsonObject target,
        JsonObject definition,
        Map<String, JsonObject> allDefinitions
    ) {
        if (definition.has("type") && definition.get("type").isJsonPrimitive()) {
            target.addProperty("type", definition.get("type").getAsString());
        }
        if (definition.has("random_sequence") && definition.get("random_sequence").isJsonPrimitive()) {
            target.addProperty("random_sequence", definition.get("random_sequence").getAsString());
        }
        if (definition.has("functions") && definition.get("functions").isJsonArray()) {
            target.add("functions", copyTree(definition.get("functions")));
            target.add(
                "function_types",
                typedElementIds(definition.getAsJsonArray("functions"), "function")
            );
        }
        JsonArray pools = definition.has("pools") && definition.get("pools").isJsonArray()
            ? definition.getAsJsonArray("pools")
            : new JsonArray();
        JsonArray normalizedPools = normalizeLootPools(definition, allDefinitions);
        int topLevelEntries = 0;
        TreeSet<String> referencedTables = new TreeSet<>();
        for (JsonElement poolElement : pools) {
            if (!poolElement.isJsonObject()) {
                continue;
            }
            JsonObject pool = poolElement.getAsJsonObject();
            if (pool.has("entries") && pool.get("entries").isJsonArray()) {
                JsonArray entries = pool.getAsJsonArray("entries");
                topLevelEntries += entries.size();
                collectReferencedLootTables(entries, referencedTables);
            }
        }
        target.addProperty("pool_count", pools.size());
        target.add("pools", normalizedPools);
        target.addProperty("top_level_entry_count", topLevelEntries);
        JsonArray references = new JsonArray();
        referencedTables.forEach(references::add);
        target.add("referenced_loot_tables", references);

        LootCandidates candidates = new LootCandidates();
        collectLootCandidates(definition, allDefinitions, candidates, new TreeSet<>());
        JsonArray itemIds = new JsonArray();
        candidates.items.forEach(itemIds::add);
        JsonArray itemTags = new JsonArray();
        candidates.tags.forEach(itemTags::add);
        target.addProperty("possible_item_count", itemIds.size());
        target.add("possible_item_ids", itemIds);
        target.add("possible_item_tags", itemTags);
        target.addProperty("possible_items_complete", false);
        target.addProperty("possible_items_analysis", "static_candidates_including_nested_tables");
    }

    static JsonArray normalizeLootPools(
        JsonObject definition,
        Map<String, JsonObject> allDefinitions
    ) {
        JsonArray result = new JsonArray();
        if (!definition.has("pools") || !definition.get("pools").isJsonArray()) {
            return result;
        }
        JsonArray pools = definition.getAsJsonArray("pools");
        for (int poolIndex = 0; poolIndex < pools.size(); poolIndex++) {
            JsonElement poolElement = pools.get(poolIndex);
            if (!poolElement.isJsonObject()) {
                continue;
            }
            JsonObject pool = poolElement.getAsJsonObject();
            JsonObject normalized = new JsonObject();
            normalized.addProperty("pool_index", poolIndex);
            copyJsonField(pool, normalized, "rolls");
            copyJsonField(pool, normalized, "bonus_rolls");

            JsonArray conditions = copiedArray(pool, "conditions");
            JsonArray functions = copiedArray(pool, "functions");
            JsonArray entries = normalizeLootEntries(pool.get("entries"));
            normalized.add("conditions", conditions);
            normalized.add("condition_types", typedElementIds(conditions, "condition"));
            normalized.add("functions", functions);
            normalized.add("function_types", typedElementIds(functions, "function"));
            normalized.addProperty("entry_count", entries.size());
            normalized.add("entries", entries);

            LootCandidates candidates = new LootCandidates();
            collectLootCandidates(pool, allDefinitions, candidates, new TreeSet<>());
            normalized.add("possible_item_ids", stringArray(candidates.items));
            normalized.add("possible_item_tags", stringArray(candidates.tags));
            normalized.addProperty("possible_items_complete", false);
            result.add(normalized);
        }
        return result;
    }

    private static JsonArray normalizeLootEntries(JsonElement entriesElement) {
        JsonArray result = new JsonArray();
        if (entriesElement == null || !entriesElement.isJsonArray()) {
            return result;
        }
        JsonArray entries = entriesElement.getAsJsonArray();
        for (int entryIndex = 0; entryIndex < entries.size(); entryIndex++) {
            JsonElement entryElement = entries.get(entryIndex);
            if (!entryElement.isJsonObject()) {
                continue;
            }
            JsonObject entry = entryElement.getAsJsonObject();
            JsonObject normalized = new JsonObject();
            normalized.addProperty("entry_index", entryIndex);
            String type = stringValue(entry.get("type"));
            String kind = idPath(type);
            if (type != null) {
                normalized.addProperty("entry_type", type);
                normalized.addProperty("entry_kind", kind);
            } else {
                normalized.addProperty("entry_kind", "unknown");
            }

            String reference = lootEntryReference(entry);
            if (reference != null) {
                normalized.addProperty("name", reference);
                switch (kind) {
                    case "item": normalized.addProperty("item_id", reference); break;
                    case "tag": normalized.addProperty("tag_id", reference); break;
                    case "loot_table": normalized.addProperty("loot_table_id", reference); break;
                    case "dynamic": normalized.addProperty("dynamic_id", reference); break;
                    default: break;
                }
            }
            copyJsonField(entry, normalized, "weight");
            copyJsonField(entry, normalized, "quality");
            copyJsonField(entry, normalized, "expand");

            JsonArray conditions = copiedArray(entry, "conditions");
            JsonArray functions = copiedArray(entry, "functions");
            JsonArray children = normalizeLootEntries(entry.get("children"));
            normalized.add("conditions", conditions);
            normalized.add("condition_types", typedElementIds(conditions, "condition"));
            normalized.add("functions", functions);
            normalized.add("function_types", typedElementIds(functions, "function"));
            normalized.addProperty("child_count", children.size());
            normalized.add("children", children);
            normalized.addProperty("normalization_status", type == null ? "partial" : "complete");
            result.add(normalized);
        }
        return result;
    }

    private static JsonArray copiedArray(JsonObject source, String field) {
        return source.has(field) && source.get(field).isJsonArray()
            ? copyTree(source.getAsJsonArray(field))
            : new JsonArray();
    }

    private static JsonArray typedElementIds(JsonArray values, String typeField) {
        TreeSet<String> types = new TreeSet<>();
        for (JsonElement value : values) {
            if (!value.isJsonObject()) {
                continue;
            }
            String type = stringValue(value.getAsJsonObject().get(typeField));
            if (type != null) {
                types.add(type);
            }
        }
        return stringArray(types);
    }

    private static void copyJsonField(JsonObject source, JsonObject target, String field) {
        if (source.has(field)) {
            target.add(field, copyTree(source.get(field)));
        }
    }

    private static String lootEntryReference(JsonObject entry) {
        String name = stringValue(entry.get("name"));
        if (name == null) name = stringValue(entry.get("value"));
        if (name == null || !name.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+")) return null;
        return new ResourceLocation(name).toString();
    }

    private static void collectLootCandidates(
        JsonElement element,
        Map<String, JsonObject> definitions,
        LootCandidates target,
        Set<String> visiting
    ) {
        if (element == null || element.isJsonNull()) {
            return;
        }
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collectLootCandidates(child, definitions, target, visiting);
            }
            return;
        }
        if (!element.isJsonObject()) {
            return;
        }
        JsonObject object = element.getAsJsonObject();
        String type = object.has("type") && object.get("type").isJsonPrimitive()
            ? object.get("type").getAsString()
            : "";
        String reference = lootEntryReference(object);
        if ((type.equals("item") || type.endsWith(":item")) && reference != null) {
            target.items.add(reference);
        } else if ((type.equals("tag") || type.endsWith(":tag")) && reference != null) {
            target.tags.add(reference);
        } else if ((type.equals("loot_table") || type.endsWith(":loot_table"))
            && reference != null) {
            JsonObject nested = definitions.get(reference);
            if (nested != null && visiting.add(reference)) {
                collectLootCandidates(nested, definitions, target, visiting);
                visiting.remove(reference);
            }
        }
        object.entrySet().forEach(entry -> collectLootCandidates(entry.getValue(), definitions, target, visiting));
    }

    private static void collectReferencedLootTables(JsonArray entries, Set<String> target) {
        for (JsonElement element : entries) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject entry = element.getAsJsonObject();
            String type = entry.has("type") && entry.get("type").isJsonPrimitive()
                ? entry.get("type").getAsString()
                : "";
            String reference = lootEntryReference(entry);
            if ((type.equals("loot_table") || type.endsWith(":loot_table"))
                && reference != null) {
                target.add(reference);
            }
            if (entry.has("children") && entry.get("children").isJsonArray()) {
                collectReferencedLootTables(entry.getAsJsonArray("children"), target);
            }
        }
    }

    private static void collectReferencedLootTables(JsonElement element, Set<ResourceLocation> target) {
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collectReferencedLootTables(child, target);
            }
            return;
        }
        if (!element.isJsonObject()) {
            return;
        }
        JsonObject object = element.getAsJsonObject();
        String type = object.has("type") && object.get("type").isJsonPrimitive()
            ? object.get("type").getAsString()
            : "";
        String reference = lootEntryReference(object);
        if ((type.equals("loot_table") || type.endsWith(":loot_table"))
            && reference != null) {
            try {
                target.add(new ResourceLocation(reference));
            } catch (RuntimeException ignored) {
            }
        }
        object.entrySet().forEach(entry -> collectReferencedLootTables(entry.getValue(), target));
    }

    private static JsonObject baseId(ResourceLocation id) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id.toString());
        json.addProperty("namespace", id.getNamespace());
        json.addProperty("path", id.getPath());
        return json;
    }

    private static String exportPath(ExportContext context, Path path) {
        return context.root().relativize(path).toString().replace('\\', '/');
    }

    private static final class LootCandidates {
        private final Set<String> items = new TreeSet<>();
        private final Set<String> tags = new TreeSet<>();
    }
}
