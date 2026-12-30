package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.*;
import com.google.gson.*;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import java.util.*;

public final class ContentAssociationStage extends OnceStage {
    public static final String ID = "content_associations";
    @Override public String id() { return ID; }

    @Override protected void run(ExportContext context) throws Exception {
        exportCreativeTabs(context);
        Map<ResourceLocation,Map<ResourceLocation,JsonObject>> byType = new TreeMap<>();
        for (ResourceLocation root : new TreeSet<>(ForgeRegistries.BLOCKS.getKeys())) {
            tiles(context, root, (id, tile) -> {
                ResourceLocation type = TileEntity.getKey(tile.getClass());
                if (type == null || !(context.matches(type) || context.matches(id))) return;
                JsonObject block = base(id);
                Block registered = ForgeRegistries.BLOCKS.getValue(root);
                block.add("names", context.names(registered.getTranslationKey() + ".name"));
                Item item = Item.getItemFromBlock(registered);
                if (item != net.minecraft.init.Items.AIR) {
                    block.addProperty("item", item.getRegistryName() + id.getPath().substring(root.getPath().length()));
                }
                block.addProperty("menu_provider", tile instanceof IInventory);
                if (tile.getDisplayName() != null) block.add("menu_names", context.componentNames(tile.getDisplayName()));
                byType.computeIfAbsent(type, key -> new TreeMap<>()).put(id, block);
            });
        }
        JsonArray types = new JsonArray(), machines = new JsonArray();
        byType.forEach((id, members) -> {
            JsonObject row = base(id), machine = base(id);
            JsonArray keys = new JsonArray(), blocks = new JsonArray();
            members.forEach((key, value) -> { keys.add(key.toString()); blocks.add(value); });
            row.addProperty("selected_namespace", context.matches(id));
            row.addProperty("inclusion_reason", context.matches(id) ? "target_type" : "used_by_target_block");
            row.addProperty("block_count", keys.size());
            row.add("blocks", keys);
            types.add(row);
            machine.addProperty("block_count", blocks.size());
            machine.add("blocks", blocks);
            machine.addProperty("recipe_type_relation_source", "jei_category_catalysts");
            machines.add(machine);
        });
        context.writeJson("registries/block_entity_types.json", registry("block_entity_types", types));
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-machines/v1");
        root.addProperty("count", machines.size());
        root.addProperty("recipe_type_relations", "recipes/jei/categories.json#categories[].catalysts");
        root.add("machines", machines);
        context.writeJson("registries/machines.json", root);
        JsonObject menus = registry("menu_types", new JsonArray());
        menus.addProperty("association_status", "unavailable");
        context.writeJson("registries/menu_types.json", menus);
        context.report().addCount(ID, "machines", machines.size());
    }

    interface TileVisitor { void accept(ResourceLocation id, TileEntity tile) throws Exception; }

    static void tiles(ExportContext context, ResourceLocation id, TileVisitor visitor) {
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        try {
            // Facing, power and growth states are not separate inventory objects.
            // Use the very same address set as the block registry and icon stages.
            for (Map.Entry<ResourceLocation,ItemStack> row : context.stacks().blockVariants(id).entrySet()) {
                try {
                    ItemStack stack = row.getValue();
                    IBlockState state = row.getKey().equals(id) ? block.getDefaultState() :
                        block.getStateFromMeta(stack.getMetadata());
                    if (!block.hasTileEntity(state)) continue;
                    TileEntity tile = block.createTileEntity(context.minecraft().world, state);
                    if (tile == null) continue;
                    tile.setWorld(context.minecraft().world);
                    visitor.accept(row.getKey(), tile);
                } catch (Throwable failure) { context.report().error(ID, row.getKey(), failure); }
            }
        } catch (Throwable failure) { context.report().error(ID, id, failure); }
    }

    static ResourceLocation tabId(String label, int index) {
        String[] parts = label.split("[:.]", 2);
        String ns = parts.length == 2 ? parts[0].toLowerCase(Locale.ROOT) : index < 12 ? "minecraft" : "forge";
        if (!ns.matches("[a-z0-9_.-]+")) ns = "forge";
        String key = parts[parts.length - 1].replaceAll("([a-z])([A-Z])", "$1_$2");
        return new ResourceLocation(ns, ClassicStacks.path(key));
    }

    static void exportCreativeTabs(ExportContext context) throws Exception {
        Map<String,JsonObject> output = new TreeMap<>();
        for (CreativeTabs tab : CreativeTabs.CREATIVE_TAB_ARRAY) {
            if (tab == null) continue;
            try {
                ResourceLocation id = tabId(tab.getTabLabel(), tab.getIndex());
                if (output.containsKey(id.toString())) id = new ResourceLocation(id.getNamespace(), id.getPath() + "_" + tab.getIndex());
                boolean selected = context.matches(id);
                NonNullList<ItemStack> stacks = NonNullList.create();
                if (tab != CreativeTabs.HOTBAR && tab != CreativeTabs.INVENTORY) tab.displayAllRelevantItems(stacks);
                Map<String,JsonObject> unique = new LinkedHashMap<>();
                for (ItemStack stack : stacks) {
                    if (stack.isEmpty() || !selected && !context.matches(stack.getItem().getRegistryName())) continue;
                    JsonObject row = context.stackJson(stack);
                    unique.putIfAbsent(row.toString(), row);
                }
                if (!selected && unique.isEmpty()) continue;
                JsonObject row = base(id);
                row.addProperty("selected_namespace", selected);
                row.addProperty("inclusion_reason", selected ? "target_tab" : "contains_target_items");
                row.addProperty("translation_key", tab.getTranslationKey());
                row.add("names", context.names(tab.getTranslationKey()));
                row.add("icon", context.stackJson(tab.getIcon()));
                JsonArray items = new JsonArray();
                unique.values().forEach(items::add);
                row.add("items", items);
                row.addProperty("item_count", items.size());
                output.put(id.toString(), row);
            } catch (Throwable failure) { context.report().error(ID, "creative_tab", failure); }
        }
        JsonArray tabs = new JsonArray();
        output.values().forEach(tabs::add);
        JsonObject root = registry("creative_tabs", tabs);
        root.addProperty("membership_scope", "display_items");
        context.writeJson("registries/creative_tabs.json", root);
        context.report().addCount(ID, "creative_tabs", tabs.size());
    }

    static JsonObject base(ResourceLocation id) {
        JsonObject row = new JsonObject();
        row.addProperty("id", id.toString());
        row.addProperty("namespace", id.getNamespace());
        row.addProperty("path", id.getPath());
        return row;
    }

    static JsonObject registry(String name, JsonArray rows) {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-registry/v1");
        root.addProperty("registry", name);
        root.addProperty("count", rows.size());
        root.add("entries", rows);
        return root;
    }
}
