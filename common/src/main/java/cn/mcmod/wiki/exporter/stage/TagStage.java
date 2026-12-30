package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.OnceStage;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagCollection;
import net.minecraft.tags.TagContainer;

import java.util.Comparator;
import java.util.Map;

public final class TagStage extends OnceStage {
    public static final String ID = "tags";

    @Override
    public String id() {
        return ID;
    }

    @Override
    protected void run(ExportContext context) throws Exception {
        TagContainer live = context.minecraft().getSingleplayerServer() == null
            ? context.minecraft().getConnection().getTags()
            : context.minecraft().getSingleplayerServer().getTags();
        JsonArray registryData = new JsonArray();
        export(context, registryData, Registry.BLOCK, live.getBlocks());
        export(context, registryData, Registry.ENTITY_TYPE, live.getEntityTypes());
        export(context, registryData, Registry.FLUID, live.getFluids());
        export(context, registryData, Registry.ITEM, live.getItems());
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-tags/v1");
        root.addProperty("registry_count", registryData.size());
        root.add("registries", registryData);
        context.writeJson("tags/tags.json", root);
        context.report().addCount(ID, "registries", registryData.size());
    }

    private static <T> void export(ExportContext context, JsonArray registries, Registry<T> registry, TagCollection<T> collection) {
        JsonObject output = new JsonObject();
        output.addProperty("registry", registry.key().location().toString());
        JsonArray tags = new JsonArray();
        collection.getAllTags().entrySet().stream()
            .sorted(Map.Entry.comparingByKey(Comparator.comparing(ResourceLocation::toString)))
            .forEach(entry -> {
                ResourceLocation key = entry.getKey();
                JsonObject tag = new JsonObject();
                tag.addProperty("id", key.toString());
                JsonArray values = new JsonArray();
                boolean relevant = context.matches(key);
                for (T value : entry.getValue().getValues()) {
                    ResourceLocation id = registry.getKey(value);
                    if (id != null) {
                        values.add(id.toString());
                        relevant |= context.matches(id);
                    }
                }
                tag.add("values", values);
                tag.addProperty("value_count", values.size());
                if (relevant) tags.add(tag);
            });
        output.add("tags", tags);
        output.addProperty("tag_count", tags.size());
        if (tags.size() > 0) registries.add(output);
    }
}
