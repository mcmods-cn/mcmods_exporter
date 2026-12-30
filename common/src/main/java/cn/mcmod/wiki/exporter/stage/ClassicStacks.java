package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import com.google.common.hash.Hashing;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import mezz.jei.api.ingredients.VanillaTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.oredict.OreDictionary;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/** Per-export inventory. Keep real registry roots and give enumerable stacks addressable children. */
public final class ClassicStacks {
    private final ExportContext context;
    private Map<Item,List<ItemStack>> jeiVariants;
    private final Map<Item, Map<ResourceLocation, ItemStack>> catalog = new IdentityHashMap<>();

    public ClassicStacks(ExportContext context) { this.context = context; }

    static String path(String raw) {
        String path = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_./-]", "_");
        if (path.isEmpty() || path.startsWith("/") || path.endsWith("/") ||
            Arrays.stream(path.split("/")).anyMatch(p -> p.isEmpty() || p.equals("..") || p.equals("."))) {
            return "id_" + digest(raw);
        }
        return path;
    }

    static String digest(String value) {
        return Hashing.sha256().hashString(value, StandardCharsets.UTF_8).toString().substring(0, 16);
    }

    static ResourceLocation fluidId(Fluid fluid) {
        ResourceLocation name = new ResourceLocation(FluidRegistry.getDefaultFluidName(fluid));
        return new ResourceLocation(name.getNamespace(), path(name.getPath()));
    }

    static ResourceLocation variant(ResourceLocation base, int meta, String snbt) {
        if (meta == 0 && snbt == null) return base;
        return new ResourceLocation(base.getNamespace(), base.getPath() + "/__meta/" + meta
            + (snbt == null ? "" : "/nbt_" + digest(snbt)));
    }

    private static ResourceLocation exact(ItemStack stack) {
        return variant(stack.getItem().getRegistryName(), stack.getItemDamage(),
            stack.hasTagCompound() ? stack.getTagCompound().toString() : null);
    }

    Map<ResourceLocation, ItemStack> variants(Item item) {
        Map<ResourceLocation, ItemStack> known = catalog.get(item);
        if (known != null) return known;
        Map<ResourceLocation, ItemStack> rows = new LinkedHashMap<>();
        catalog.put(item, rows);
        rows.put(item.getRegistryName(), new ItemStack(item));
        Set<CreativeTabs> tabs = new LinkedHashSet<>();
        tabs.add(CreativeTabs.SEARCH);
        try { Collections.addAll(tabs, item.getCreativeTabs()); }
        catch (Throwable failure) { context.report().error("registry_data", item.getRegistryName(), failure); }
        for (CreativeTabs tab : tabs) {
            if (tab == null) continue;
            try {
                NonNullList<ItemStack> stacks = NonNullList.create();
                item.getSubItems(tab, stacks);
                for (ItemStack stack : stacks) {
                    if (!stack.isEmpty() && stack.getItem() == item) rows.putIfAbsent(exact(stack), stack.copy());
                }
            } catch (Throwable failure) {
                context.report().error("registry_data", item.getRegistryName(), failure);
            }
        }
        Block block = Block.getBlockFromItem(item);
        if (block != Blocks.AIR) {
            try {
                NonNullList<ItemStack> stacks = NonNullList.create();
                block.getSubBlocks(CreativeTabs.SEARCH, stacks);
                for (ItemStack stack : stacks) {
                    if (!stack.isEmpty() && stack.getItem() == item) rows.putIfAbsent(exact(stack), stack.copy());
                }
            } catch (Throwable failure) { context.report().error("registry_data", item.getRegistryName(), failure); }
        }
        // Plugins may expose NBT variants that never appear on the search tab.
        if (jeiVariants == null) {
            jeiVariants = new IdentityHashMap<>();
            try {
                if (McModsJeiPlugin.ingredients() != null && McModsJeiPlugin.runtime() != null) {
                    for (ItemStack value : McModsJeiPlugin.ingredients().getAllIngredients(VanillaTypes.ITEM)) {
                        if (!value.isEmpty()) jeiVariants.computeIfAbsent(value.getItem(), k -> new ArrayList<>()).add(value);
                    }
                }
            } catch (Throwable failure) { context.report().error("registry_data", "jei_variants", failure); }
        }
        for (ItemStack value : jeiVariants.getOrDefault(item, Collections.emptyList())) {
            rows.putIfAbsent(exact(value), value.copy());
        }
        return rows;
    }

    Map<ResourceLocation,ItemStack> blockVariants(ResourceLocation blockId) {
        Item item = Item.getItemFromBlock(ForgeRegistries.BLOCKS.getValue(blockId));
        if (item == null || item == Items.AIR) return Collections.singletonMap(blockId, ItemStack.EMPTY);
        Map<ResourceLocation,ItemStack> rows = new LinkedHashMap<>();
        variants(item).forEach((variant, stack) -> {
            String suffix = variant.getPath().substring(item.getRegistryName().getPath().length());
            rows.put(new ResourceLocation(blockId.getNamespace(), blockId.getPath() + suffix), stack);
        });
        return rows;
    }

    public ResourceLocation id(ItemStack stack) {
        Item item = stack.getItem();
        ResourceLocation base = item.getRegistryName();
        if (stack.getItemDamage() == 0 && !stack.hasTagCompound()) return base;
        Map<ResourceLocation, ItemStack> rows = variants(item);
        ResourceLocation exact = exact(stack);
        if (rows.containsKey(exact)) return exact;
        ResourceLocation meta = variant(base, stack.getItemDamage(), null);
        if (rows.containsKey(meta) || item.getHasSubtypes() || !stack.isItemStackDamageable()) return meta;
        return base;
    }

    List<ItemStack> expand(ItemStack stack) {
        if (stack.isEmpty()) return Collections.emptyList();
        if (stack.getItemDamage() != OreDictionary.WILDCARD_VALUE) return Collections.singletonList(stack);
        return variants(stack.getItem()).values().stream().filter(s -> !s.isEmpty()).map(s -> {
            ItemStack copy = s.copy();
            copy.setCount(stack.getCount());
            if (stack.hasTagCompound()) copy.setTagCompound(stack.getTagCompound().copy());
            return copy;
        }).collect(Collectors.toList());
    }
}
