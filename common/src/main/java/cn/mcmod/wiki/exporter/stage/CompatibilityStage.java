package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.OnceStage;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import cn.mcmod.wiki.exporter.task.ExportPipeline;

/** Emits an importer-readable declaration instead of silently omitting data. */
public final class CompatibilityStage extends OnceStage {
    public static final String ID = "compatibility";

    @Override
    public String id() {
        return ID;
    }

    @Override
    protected void run(ExportContext context) throws Exception {
        JsonArray capabilities = new JsonArray();
        capabilities.add(capability("registries", "available", "forge_registry_and_sub_items"));
        capabilities.add(capability("languages", "available", "effective_client_resources"));
        capabilities.add(capability("tags", context.minecraft().world == null ? "degraded" : "available", "forge_ore_dictionary_and_fluid_registry"));
        capabilities.add(capability("worldgen", "degraded", "biomes_dimensions_structure_starts_and_loot"));
        capabilities.add(capability("advancements", context.minecraft().getConnection() == null && context.minecraft().getIntegratedServer() == null ? "unavailable" : "available", "client_sync_or_integrated_server"));
        capabilities.add(capability("entity_runtime_properties", context.minecraft().world == null ? "unavailable" : "available", "temporary_default_entity"));
        capabilities.add(capability("block_entity_uv_models", "degraded", "static_tesr_model_boxes"));
        capabilities.add(capability("biome_entity_spawns", context.minecraft().world == null ? "unavailable" : "available", "runtime_biome_registry"));
        capabilities.add(capability("jei_layouts", ExportPipeline.jeiAvailable() ? "available" : "unavailable", "required_jei_runtime"));

        capabilities.add(capability("jei_recipe_gui", ExportPipeline.jeiAvailable() ? "available" : "unavailable", "jei4_recipe_layout_capture"));
        capabilities.add(capability("recipes", "available", "forge_recipes_and_furnace"));
        capabilities.add(capability("entity_models", "degraded", "static_model_boxes"));
        capabilities.add(capability("natural_generation", "unavailable", "no_configured_feature_registry"));
        capabilities.add(capability("menu_types", "unavailable", "no_menu_registry"));
        capabilities.add(capability("villager_trades", "degraded", "forge_career_sampling"));
        capabilities.add(capability("loot_tables", context.minecraft().getIntegratedServer() == null ? "degraded" : "available", "loot_table_manager_or_installed_assets"));
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-capabilities/v1");
        root.addProperty("minecraft_version", net.minecraftforge.common.ForgeVersion.mcVersion);
        root.addProperty("loader", "forge");
        root.addProperty("profile", context.config().profile().wireId());
        root.addProperty("format_contract", "mcmods-export/v1");
        root.addProperty("binary_compatibility", "exact_minecraft_version_build_required");
        root.addProperty("porting_policy", "optional_or_version_specific_features_must_degrade_without_breaking_core_export");
        root.add("capabilities", capabilities);
        context.writeJson("compatibility/capabilities.json", root);
        context.report().addCount(ID, "capabilities", capabilities.size());
    }

    private static JsonObject capability(String id, String status, String source) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("status", status);
        json.addProperty("source", source);
        return json;
    }

}
