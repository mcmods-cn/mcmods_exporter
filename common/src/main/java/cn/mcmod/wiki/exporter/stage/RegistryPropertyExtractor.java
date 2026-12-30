package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.ai.attributes.IAttribute;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.*;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import java.util.*;

final class RegistryPropertyExtractor {
    private static final Map<String,Integer> VANILLA_MINING_LEVELS = ImmutableMap.of(
        "wood", 0, "stone", 1, "iron", 2, "diamond", 3, "netherite", 4);

    static void addItemProperties(JsonObject json, Item item, ItemStack stack) {
        json.add("item_tags", TagStage.tags(stack));
        json.addProperty("use_animation", stack.getItemUseAction().name().toLowerCase(Locale.ROOT));
        json.addProperty("use_duration_ticks", stack.getMaxItemUseDuration());
        if (item.hasContainerItem(stack)) {
            ItemStack remainder = item.getContainerItem(stack);
            if (!remainder.isEmpty()) json.addProperty("crafting_remainder", remainder.getItem().getRegistryName().toString());
        }
        JsonObject durability = new JsonObject();
        durability.addProperty("damageable", stack.isItemStackDamageable());
        durability.addProperty("max_damage", Math.max(0, stack.getMaxDamage()));
        json.add("durability", durability);

        Set<String> types = new LinkedHashSet<>(new TreeSet<>(item.getToolClasses(stack)));
        if (item instanceof ItemPickaxe) types.add("pickaxe");
        if (item instanceof ItemAxe) types.add("axe");
        if (item instanceof ItemSpade) types.add("shovel");
        if (item instanceof ItemHoe) types.add("hoe");
        if (item instanceof ItemSword) types.add("sword");
        if (item instanceof ItemShears) types.add("shears");
        if (!types.isEmpty()) {
            JsonObject tool = new JsonObject();
            tool.add("types", strings(types));
            Item.ToolMaterial material = ClassicAccess.field(item, "toolMaterial", "material", "field_77862_b", "field_150933_b", "field_77843_a");
            if (material != null) {
                JsonObject tier = new JsonObject();
                if (material.ordinal() < 5) tier.addProperty("id", "minecraft:" + material.name().toLowerCase(Locale.ROOT));
                tier.addProperty("mining_level", Math.max(0, material.getHarvestLevel()));
                tier.addProperty("durability", Math.max(0, material.getMaxUses()));
                tier.addProperty("mining_speed", material.getEfficiency());
                tier.addProperty("attack_damage_bonus", material.getAttackDamage());
                tier.addProperty("enchantment_value", Math.max(0, material.getEnchantability()));
                tier.add("repair_items", repair(material.getRepairItemStack()));
                tool.add("tier", tier);
            }
            json.add("tool", tool);
        }
        if (item instanceof ItemBow) types.add("bow");
        if (item instanceof ItemBlock) types.add("block_item");
        if (item instanceof ItemShield) types.add("shield");
        if (item instanceof ItemFishingRod) types.add("fishing_rod");
        if (item instanceof ItemElytra) types.add("elytra");
        if (item instanceof ItemArmor) {
            types.add("armor");
            ItemArmor piece = (ItemArmor) item;
            ItemArmor.ArmorMaterial material = piece.getArmorMaterial();
            JsonObject armor = new JsonObject();
            String slot = piece.armorType.getName();
            json.addProperty("equipment_slot", slot);
            armor.addProperty("type", slot);
            armor.addProperty("slot", slot);
            armor.addProperty("material", material.getName());
            armor.addProperty("defense", piece.damageReduceAmount);
            armor.addProperty("toughness", piece.toughness);
            armor.addProperty("knockback_resistance", 0);
            armor.addProperty("enchantment_value", Math.max(0, material.getEnchantability()));
            armor.add("repair_items", repair(material.getRepairItemStack()));
            json.add("armor", armor);
        }
        if (item instanceof ItemFood) {
            types.add("food");
            ItemFood food = (ItemFood) item;
            JsonObject info = new JsonObject();
            info.addProperty("nutrition", Math.max(0, food.getHealAmount(stack)));
            info.addProperty("saturation_modifier", Math.max(0, food.getSaturationModifier(stack)));
            info.addProperty("meat", food.isWolfsFavoriteMeat());
            info.addProperty("always_edible", Boolean.TRUE.equals(ClassicAccess.field(food, "alwaysEdible", "field_77852_bZ")));
            info.addProperty("fast_food", stack.getMaxItemUseDuration() < 32);
            JsonArray effects = new JsonArray();
            PotionEffect effect = ClassicAccess.field(food, "potionId", "field_77851_ca");
            Float chance = ClassicAccess.field(food, "potionEffectProbability", "field_77858_cd");
            if (effect != null && chance != null && chance >= 0 && chance <= 1) {
                JsonObject value = new JsonObject();
                value.addProperty("effect", effect.getPotion().getRegistryName().toString());
                value.addProperty("probability", chance);
                value.addProperty("duration_ticks", effect.getDuration());
                value.addProperty("amplifier", effect.getAmplifier());
                value.addProperty("ambient", effect.getIsAmbient());
                value.addProperty("visible", effect.doesShowParticles());
                value.addProperty("show_icon", effect.getPotion().hasStatusIcon());
                effects.add(value);
            }
            info.add("effects", effects);
            json.add("food", info);
        }
        if (types.isEmpty()) types.add("item");
        json.add("item_types", strings(types));
        json.addProperty("primary_type", types.iterator().next());
        JsonObject enchanting = new JsonObject();
        enchanting.addProperty("enchantable", stack.isItemEnchantable());
        enchanting.addProperty("enchantment_value", Math.max(0, item.getItemEnchantability(stack)));
        Set<String> enchantments = new TreeSet<>();
        ForgeRegistries.ENCHANTMENTS.forEach(e -> {
            if (e.canApply(stack)) enchantments.add(e.getRegistryName().toString());
        });
        enchanting.add("compatible_enchantments", strings(enchantments));
        json.add("enchanting", enchanting);

        JsonArray slots = new JsonArray();
        JsonObject combat = new JsonObject();
        for (EntityEquipmentSlot slot : EntityEquipmentSlot.values()) {
            com.google.common.collect.Multimap<String,AttributeModifier> modifiers = stack.getAttributeModifiers(slot);
            if (modifiers.isEmpty()) continue;
            JsonObject entry = new JsonObject();
            entry.addProperty("slot", slot.getName());
            JsonArray values = new JsonArray();
            modifiers.forEach((key, mod) -> values.add(attribute(key, mod)));
            entry.add("modifiers", values);
            slots.add(entry);
            if (slot == EntityEquipmentSlot.MAINHAND) {
                for (IAttribute attribute : new IAttribute[]{SharedMonsterAttributes.ATTACK_DAMAGE, SharedMonsterAttributes.ATTACK_SPEED}) {
                    Collection<AttributeModifier> list = modifiers.get(attribute.getName());
                    if (list.isEmpty()) continue;
                    boolean damage = attribute == SharedMonsterAttributes.ATTACK_DAMAGE;
                    String key = damage ? "attack_damage" : "attack_speed";
                    combat.addProperty(key, equippedValue(attribute, damage ? 1 : 4, list));
                    combat.addProperty(key + "_modifier", list.stream().filter(m -> m.getOperation() == 0).mapToDouble(AttributeModifier::getAmount).sum());
                }
            }
        }
        json.add("attribute_modifiers", slots);
        if (combat.size() > 0) json.add("combat", combat);
    }

    private static JsonArray repair(ItemStack stack) {
        JsonArray values = new JsonArray();
        if (stack != null && !stack.isEmpty()) values.add(stack.getItem().getRegistryName().toString());
        return values;
    }

    static String attributeId(String name) {
        String key = name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        return key.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") ? key : "minecraft:" + ClassicStacks.path(key);
    }

    static JsonObject attribute(String key, AttributeModifier modifier) {
        JsonObject result = new JsonObject();
        result.addProperty("attribute", attributeId(key));
        result.addProperty("id", modifier.getID().toString());
        result.addProperty("name", modifier.getName());
        result.addProperty("amount", modifier.getAmount());
        result.addProperty("operation_id", modifier.getOperation());
        result.addProperty("operation", new String[]{"addition","multiply_base","multiply_total"}[modifier.getOperation()]);
        return result;
    }

    static double equippedValue(IAttribute attribute, double base, Collection<AttributeModifier> modifiers) {
        for (AttributeModifier mod : modifiers) if (mod.getOperation() == 0) base += mod.getAmount();
        double result = base;
        for (AttributeModifier mod : modifiers) if (mod.getOperation() == 1) result += base * mod.getAmount();
        for (AttributeModifier mod : modifiers) if (mod.getOperation() == 2) result *= 1 + mod.getAmount();
        return attribute.clampValue(result);
    }

    static void addBlockProperties(ExportContext context, JsonObject row, Block block, IBlockState state) {
        row.addProperty("friction", block.slipperiness);
        row.addProperty("light_emission", state.getLightValue());
        row.addProperty("blocks_motion", state.getMaterial().blocksMovement());
        row.addProperty("solid", state.getMaterial().isSolid());
        row.addProperty("liquid", state.getMaterial().isLiquid());
        row.addProperty("randomly_ticking", block.getTickRandomly());
        row.addProperty("piston_reaction", state.getPushReaction().name().toLowerCase(Locale.ROOT));
        String tool = block.getHarvestTool(state);
        int level = block.getHarvestLevel(state);
        row.addProperty("requires_correct_tool", !state.getMaterial().isToolNotRequired());
        if (tool != null) row.add("preferred_tools", strings(Collections.singleton(tool)));
        if (level >= 0) row.addProperty("required_mining_level", level);
        row.addProperty("hardness", state.getBlockHardness(context.minecraft().world, BlockPos.ORIGIN));
        row.addProperty("explosion_resistance", block.getExplosionResistance(null));
    }

    static JsonObject normalizeBlockMining(Collection<String> blockTags, boolean requiresCorrectTool) {
        LinkedHashSet<String> preferredTools = new LinkedHashSet<>();
        List<String> miningTags = new ArrayList<>();
        List<String> tierTags = new ArrayList<>();
        String requiredTier = null;
        Integer requiredLevel = null;

        List<String> sortedTags = blockTags.stream().sorted().collect(java.util.stream.Collectors.toList());
        for (String tag : sortedTags) {
            String path = resourcePath(tag);
            String tool = toolFromMiningPath(path);
            if (tool != null) {
                preferredTools.add(normalizeToolName(tool));
                miningTags.add(tag);
            }

            String tier = tierFromRequirementPath(path);
            if (tier != null) {
                tierTags.add(tag);
                Integer level = miningLevel(tier, path);
                if (level != null && (requiredLevel == null || level > requiredLevel)) {
                    requiredLevel = level;
                    requiredTier = tier;
                } else if (requiredTier == null) {
                    requiredTier = tier;
                }
            }
        }

        JsonObject mining = new JsonObject();
        mining.addProperty("requires_correct_tool", requiresCorrectTool);
        mining.add("preferred_tools", strings(preferredTools));
        mining.add("mining_tags", strings(miningTags));
        mining.add("tier_tags", strings(tierTags));
        if (requiredTier != null) {
            mining.addProperty("required_tier", requiredTier);
        }
        if (requiredLevel != null) {
            mining.addProperty("required_mining_level", requiredLevel);
        }
        return mining;
    }

    private static String resourcePath(String id) {
        int separator = id.indexOf(':');
        return separator < 0 ? id : id.substring(separator + 1);
    }

    private static String toolFromMiningPath(String path) {
        int mineable = path.indexOf("mineable/");
        if (mineable >= 0) {
            return firstSegment(path.substring(mineable + "mineable/".length()));
        }
        int withSlash = path.indexOf("mineable_with/");
        if (withSlash >= 0) {
            return firstSegment(path.substring(withSlash + "mineable_with/".length()));
        }
        int withUnderscore = path.indexOf("mineable_with_");
        if (withUnderscore >= 0) {
            return firstSegment(path.substring(withUnderscore + "mineable_with_".length()));
        }
        return null;
    }

    private static String tierFromRequirementPath(String path) {
        int needs = path.lastIndexOf("needs_");
        int tool = path.lastIndexOf("_tool");
        if (needs >= 0 && tool > needs + 6) {
            return path.substring(needs + 6, tool);
        }
        int level = path.lastIndexOf("needs_tool_level_");
        if (level >= 0) {
            return "level_" + firstSegment(path.substring(level + "needs_tool_level_".length()));
        }
        return null;
    }

    private static Integer miningLevel(String tier, String path) {
        Integer vanilla = VANILLA_MINING_LEVELS.get(tier);
        if (vanilla != null) {
            return vanilla;
        }
        String numeric = tier.startsWith("level_") ? tier.substring("level_".length()) : null;
        if (numeric == null && path.contains("needs_tool_level_")) {
            numeric = path.substring(path.lastIndexOf("needs_tool_level_") + "needs_tool_level_".length());
            numeric = firstSegment(numeric);
        }
        if (numeric != null) {
            try {
                return Integer.parseInt(numeric);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String firstSegment(String value) {
        int slash = value.indexOf('/');
        return slash < 0 ? value : value.substring(0, slash);
    }

    private static String normalizeToolName(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replace('-', '_');
        if (normalized.equals("axes")) return "axe";
        if (normalized.equals("pickaxes")) return "pickaxe";
        if (normalized.equals("shovels")) return "shovel";
        if (normalized.equals("hoes")) return "hoe";
        if (normalized.equals("swords")) return "sword";
        if (normalized.equals("shears")) return "shears";
        if (normalized.endsWith("s") && normalized.length() > 1) {
            return normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static JsonArray strings(Collection<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }
}
