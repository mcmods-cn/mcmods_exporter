package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.OnceStage;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.oredict.OreDictionary;
import java.util.*;

public final class TagStage extends OnceStage {
    public static final String ID = "tags";
    @Override public String id() { return ID; }

    static String idFor(String name) {
        return "forge:oredict/" + ClassicStacks.path(name.replaceAll("([a-z0-9])([A-Z])", "$1_$2"));
    }

    static JsonArray tags(ItemStack stack) {
        JsonArray tags = new JsonArray();
        if (stack.isEmpty()) return tags;
        Arrays.stream(OreDictionary.getOreIDs(stack)).mapToObj(OreDictionary::getOreName)
            .map(TagStage::idFor).distinct().sorted().forEach(tags::add);
        return tags;
    }

    static String equivalent(List<?> alternatives) {
        if (alternatives.isEmpty()) return null;
        ItemStack first = (ItemStack) alternatives.get(0);
        return Arrays.stream(OreDictionary.getOreIDs(first)).mapToObj(OreDictionary::getOreName)
            .sorted().filter(name -> {
                List<ItemStack> values = OreDictionary.getOres(name, false);
                if (values.size() != alternatives.size()) return false;
                List<ItemStack> remaining = new ArrayList<>(values);
                for (Object candidate : alternatives) {
                    ItemStack stack = (ItemStack) candidate;
                    Optional<ItemStack> match = remaining.stream().filter(other ->
                        ItemStack.areItemsEqual(other, stack) && ItemStack.areItemStackTagsEqual(other, stack)).findFirst();
                    if (!match.isPresent()) return false;
                    remaining.remove(match.get());
                }
                return true;
            }).map(TagStage::idFor).findFirst().orElse(null);
    }

    @Override protected void run(ExportContext context) throws Exception {
        JsonArray items = new JsonArray(), blocks = new JsonArray(), fluids = new JsonArray();
        for (String name : new TreeSet<>(Arrays.asList(OreDictionary.getOreNames()))) {
            Set<String> itemIds = new TreeSet<>(), blockIds = new TreeSet<>();
            try {
                for (ItemStack raw : OreDictionary.getOres(name, false)) {
                    for (ItemStack stack : context.stacks().expand(raw)) {
                        ResourceLocation id = context.stacks().id(stack);
                        itemIds.add(id.toString());
                        Block block = Block.getBlockFromItem(stack.getItem());
                        if (block != Blocks.AIR) blockIds.add(block.getRegistryName() + id.getPath()
                            .substring(stack.getItem().getRegistryName().getPath().length()));
                    }
                }
                append(context, items, idFor(name), itemIds, name);
                append(context, blocks, idFor(name), blockIds, name);
            } catch (Throwable failure) { context.report().error(ID, "ore", failure); }
        }
        new TreeMap<>(FluidRegistry.getRegisteredFluids()).forEach((name, fluid) -> {
            ResourceLocation id = ClassicStacks.fluidId(fluid);
            append(context, fluids, "forge:fluids/" + ClassicStacks.path(name),
                Collections.singleton(id.toString()), null);
        });
        JsonArray registries = new JsonArray();
        registry(registries, "minecraft:item", items);
        registry(registries, "minecraft:block", blocks);
        registry(registries, "minecraft:fluid", fluids);
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-tags/v1");
        root.addProperty("registry_count", registries.size());
        root.add("registries", registries);
        context.writeJson("tags/tags.json", root);
        context.report().addCount(ID, "registries", registries.size());
    }

    static void append(ExportContext context, JsonArray tags, String id, Set<String> values, String oreName) {
        if (values.isEmpty() || (!context.matches(new ResourceLocation(id)) &&
            values.stream().map(ResourceLocation::new).noneMatch(context::matches))) return;
        JsonObject row = new JsonObject();
        row.addProperty("id", id);
        if (oreName != null) row.addProperty("ore_dictionary_name", oreName);
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        row.add("values", array);
        row.addProperty("value_count", array.size());
        tags.add(row);
    }

    private static void registry(JsonArray registries, String key, JsonArray tags) {
        if (tags.size() == 0) return;
        JsonObject row = new JsonObject();
        row.addProperty("registry", key);
        row.addProperty("tag_count", tags.size());
        row.add("tags", tags);
        registries.add(row);
    }
}
