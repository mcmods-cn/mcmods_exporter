package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Converts version-specific Minecraft runtime properties into the stable registry JSON model.
 * Keep loader and Minecraft-version compatibility code here instead of spreading it through stages.
 */
@SuppressWarnings("deprecation")
final class RegistryPropertyExtractor {
    private static final Map<String, Integer> VANILLA_MINING_LEVELS = Map.of(
        "wood", 0,
        "gold", 0,
        "stone", 1,
        "iron", 2,
        "diamond", 3,
        "netherite", 4
    );

    private RegistryPropertyExtractor() {
    }

    static void addItemProperties(ExportContext context, JsonObject json, Item item, ItemStack stack) {
        addItemProperties(context, json, item, stack, context.minecraft().level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT));
    }

    static void addItemProperties(ExportContext context, JsonObject json, Item item, ItemStack stack,
                                  Registry<Enchantment> enchantments) {
        List<String> itemTags = stack.getTags()
            .map(tag -> tag.location().toString())
            .sorted()
            .toList();
        json.add("item_tags", strings(itemTags));

        boolean damageable = stack.isDamageableItem();
        JsonObject durability = new JsonObject();
        durability.addProperty("damageable", damageable);
        durability.addProperty("max_damage", stack.getMaxDamage());
        json.add("durability", durability);

        var resistant = stack.get(DataComponents.DAMAGE_RESISTANT);
        json.addProperty("fire_resistant", resistant != null && resistant.types().equals(DamageTypeTags.IS_FIRE));
        json.addProperty("use_animation", stack.getUseAnimation().name().toLowerCase(Locale.ROOT));
        if (context.minecraft() != null && context.minecraft().player != null) {
            json.addProperty("use_duration_ticks", stack.getUseDuration(context.minecraft().player));
        }
        ItemStack remainder = item.getCraftingRemainder();
        if (!remainder.isEmpty()) {
            json.addProperty("crafting_remainder", BuiltInRegistries.ITEM.getKey(remainder.getItem()).toString());
        }

        LinkedHashSet<String> types = classifyItem(item, stack, itemTags);
        json.add("item_types", strings(types));
        if (!types.isEmpty()) {
            json.addProperty("primary_type", primaryType(types));
        }

        addTool(json, stack, types);
        addEnchanting(context, json, stack, enchantments);
        addAttributes(json, stack);
        addEquipment(json, stack);
        addFood(context, json, stack);
    }

    static void addBlockProperties(JsonObject json, Block block, BlockState state) {
        json.addProperty("hardness", block.defaultDestroyTime());
        json.addProperty("explosion_resistance", block.getExplosionResistance());
        json.addProperty("friction", block.getFriction());
        json.addProperty("speed_factor", block.getSpeedFactor());
        json.addProperty("jump_factor", block.getJumpFactor());
        json.addProperty("light_emission", state.getLightEmission());
        json.addProperty("blocks_motion", state.blocksMotion());
        json.addProperty("solid", state.isSolid());
        json.addProperty("liquid", state.liquid());
        json.addProperty("randomly_ticking", state.isRandomlyTicking());
        json.addProperty("piston_reaction", state.getPistonPushReaction().name().toLowerCase(Locale.ROOT));
        block.getLootTable().ifPresent(key -> json.addProperty("loot_table", key.location().toString()));

        List<String> blockTags = state.getTags()
            .map(tag -> tag.location().toString())
            .sorted()
            .toList();
        json.add("block_tags", strings(blockTags));
        JsonObject mining = normalizeBlockMining(blockTags, state.requiresCorrectToolForDrops());
        json.addProperty("requires_correct_tool", mining.get("requires_correct_tool").getAsBoolean());
        json.add("preferred_tools", mining.get("preferred_tools"));
        json.add("mining_tags", mining.get("mining_tags"));
        json.add("tier_tags", mining.get("tier_tags"));
        if (mining.has("required_tier")) {
            json.add("required_tier", mining.get("required_tier"));
        }
        if (mining.has("required_mining_level")) {
            json.add("required_mining_level", mining.get("required_mining_level"));
        }
    }

    static JsonObject normalizeBlockMining(Collection<String> blockTags, boolean requiresCorrectTool) {
        LinkedHashSet<String> preferredTools = new LinkedHashSet<>();
        List<String> miningTags = new ArrayList<>();
        List<String> tierTags = new ArrayList<>();
        String requiredTier = null;
        Integer requiredLevel = null;

        List<String> sortedTags = blockTags.stream().sorted().toList();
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

    private static int enchantmentValue(ItemStack stack) {
        var enchantable = stack.get(DataComponents.ENCHANTABLE);
        return enchantable == null ? 0 : enchantable.value();
    }

    private static JsonArray repairItems(ItemStack stack) {
        var repair = stack.get(DataComponents.REPAIRABLE);
        if (repair == null) return new JsonArray();
        return strings(repair.items().stream().map(holder -> BuiltInRegistries.ITEM.getKey(holder.value()).toString())
            .distinct().sorted().toList());
    }

    static void addTool(JsonObject json, ItemStack stack, Set<String> itemTypes) {
        var component = stack.get(DataComponents.TOOL);
        List<String> toolTypes = itemTypes.stream().filter(RegistryPropertyExtractor::isToolType).toList();
        if (toolTypes.isEmpty() && component == null) return;

        JsonObject tool = new JsonObject();
        tool.add("types", strings(toolTypes));
        if (component != null) {
            tool.addProperty("default_mining_speed", component.defaultMiningSpeed());
            tool.addProperty("damage_per_block", component.damagePerBlock());
            JsonArray rules = new JsonArray();
            for (var rule : component.rules()) {
                JsonObject row = new JsonObject();
                rule.blocks().unwrapKey().ifPresentOrElse(
                    key -> row.addProperty("tag", key.location().toString()),
                    () -> row.add("blocks", strings(rule.blocks().stream()
                        .map(block -> BuiltInRegistries.BLOCK.getKey(block.value()).toString()).sorted().toList())));
                rule.speed().ifPresent(speed -> row.addProperty("speed", speed));
                rule.correctForDrops().ifPresent(correct -> row.addProperty("correct_for_drops", correct));
                rules.add(row);
            }
            tool.add("rules", rules);
            tool.add("repair_items", repairItems(stack));
            // 1.21.4 flattens material properties into components. Only identify a tier
            // when the live properties match, including swords without a mining rule.
            var repair = stack.get(DataComponents.REPAIRABLE);
            for (var tier : List.of(ToolMaterial.WOOD, ToolMaterial.STONE, ToolMaterial.IRON,
                ToolMaterial.DIAMOND, ToolMaterial.NETHERITE, ToolMaterial.GOLD)) {
                if (tier.durability() != stack.getMaxDamage() || tier.enchantmentValue() != enchantmentValue(stack)) continue;
                boolean sword = stack.getItem() instanceof SwordItem && repair != null
                    && repair.items().unwrapKey().filter(tier.repairItems()::equals).isPresent();
                boolean matchingTool = component.rules().stream().anyMatch(rule ->
                    rule.correctForDrops().equals(java.util.Optional.of(false))
                        && rule.blocks().unwrapKey().filter(tier.incorrectBlocksForDrops()::equals).isPresent())
                    && component.rules().stream().anyMatch(rule -> rule.speed().filter(speed -> speed == tier.speed()).isPresent());
                if (!sword && !matchingTool) continue;
                JsonObject result = new JsonObject();
                String name = vanillaTierId(tier);
                result.addProperty("id", name);
                result.addProperty("mining_level", VANILLA_MINING_LEVELS.get(resourcePath(name)));
                result.addProperty("incorrect_blocks_for_drops", tier.incorrectBlocksForDrops().location().toString());
                result.addProperty("durability", stack.getMaxDamage());
                result.addProperty("mining_speed", tier.speed());
                result.addProperty("attack_damage_bonus", tier.attackDamageBonus());
                result.addProperty("enchantment_value", enchantmentValue(stack));
                result.add("repair_items", repairItems(stack));
                tool.add("tier", result);
                break;
            }
        }
        json.add("tool", tool);
    }

    private static void addEnchanting(ExportContext context, JsonObject json, ItemStack stack, Registry<Enchantment> registry) {
        JsonObject enchanting = new JsonObject();
        enchanting.addProperty("enchantable", stack.isEnchantable());
        enchanting.addProperty("enchantment_value", enchantmentValue(stack));

        JsonArray compatible = new JsonArray();
        registry.entrySet().stream()
            .sorted(Comparator.comparing(entry -> entry.getKey().location().toString()))
            .forEach(entry -> {
                try {
                    Enchantment enchantment = entry.getValue();
                    if (enchantment.canEnchant(stack)) {
                        compatible.add(entry.getKey().location().toString());
                    }
                } catch (Throwable failure) {
                    context.report().error(RegistryDataStage.ID, entry.getKey().location(), failure);
                }
            });
        enchanting.add("compatible_enchantments", compatible);
        json.add("enchanting", enchanting);
    }

    private static void addAttributes(JsonObject json, ItemStack stack) {
        List<AttributeModifier> attackDamage = new ArrayList<>();
        List<AttributeModifier> attackSpeed = new ArrayList<>();
        JsonArray slots = new JsonArray();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            List<AttributeEntry> modifiers = new ArrayList<>();
            // Use the live stack API so enchantments and loader hooks contribute too.
            stack.forEachModifier(slot, (attribute, modifier) -> {
                modifiers.add(new AttributeEntry(attribute, modifier));
                if (slot == EquipmentSlot.MAINHAND) {
                    if (attribute.equals(Attributes.ATTACK_DAMAGE)) attackDamage.add(modifier);
                    if (attribute.equals(Attributes.ATTACK_SPEED)) attackSpeed.add(modifier);
                }
            });
            if (modifiers.isEmpty()) {
                continue;
            }
            JsonObject slotJson = new JsonObject();
            slotJson.addProperty("slot", slot.getName());
            JsonArray values = new JsonArray();
            modifiers.stream()
                .sorted(Comparator
                    .comparing((AttributeEntry entry) -> attributeId(entry.attribute()))
                    .thenComparing(entry -> entry.modifier().id().toString()))
                .forEach(entry -> values.add(attributeModifier(entry.attribute(), entry.modifier())));
            slotJson.add("modifiers", values);
            slots.add(slotJson);
        }
        json.add("attribute_modifiers", slots);

        if (!attackDamage.isEmpty() || !attackSpeed.isEmpty()) {
            JsonObject combat = new JsonObject();
            addModifierSummary(combat, "attack_damage_modifier", attackDamage);
            addModifierSummary(combat, "attack_speed_modifier", attackSpeed);
            combat.addProperty("attack_damage", equippedValue(Attributes.ATTACK_DAMAGE, 1.0D, attackDamage));
            combat.addProperty("attack_speed", equippedValue(Attributes.ATTACK_SPEED, 4.0D, attackSpeed));
            json.add("combat", combat);
        }
    }

    static void addEquipment(JsonObject json, ItemStack stack) {
        var equipment = stack.get(DataComponents.EQUIPPABLE);
        if (equipment == null) return;
        EquipmentSlot slot = equipment.slot();
        json.addProperty("equipment_slot", slot.getName());
        var modifiers = new java.util.HashMap<Holder<Attribute>, List<AttributeModifier>>();
        stack.forEachModifier(slot, (key, modifier) ->
            modifiers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(modifier));
        if (!(stack.getItem() instanceof ArmorItem) && !modifiers.containsKey(Attributes.ARMOR)) return;
        for (ArmorType type : ArmorType.values()) {
            if (type.getSlot() != slot) continue;
            JsonObject armor = new JsonObject();
            armor.addProperty("type", type.getName());
            armor.addProperty("slot", slot.getName());
            equipment.assetId().ifPresent(key -> armor.addProperty("material", key.location().toString()));
            armor.addProperty("defense", (int) equippedValue(Attributes.ARMOR, 0, modifiers.getOrDefault(Attributes.ARMOR, List.of())));
            armor.addProperty("toughness", equippedValue(Attributes.ARMOR_TOUGHNESS, 0,
                modifiers.getOrDefault(Attributes.ARMOR_TOUGHNESS, List.of())));
            armor.addProperty("knockback_resistance", equippedValue(Attributes.KNOCKBACK_RESISTANCE, 0,
                modifiers.getOrDefault(Attributes.KNOCKBACK_RESISTANCE, List.of())));
            armor.addProperty("enchantment_value", enchantmentValue(stack));
            armor.add("repair_items", repairItems(stack));
            json.add("armor", armor);
            break;
        }
    }

    static void addFood(ExportContext context, JsonObject json, ItemStack stack) {
        FoodProperties properties = stack.get(DataComponents.FOOD);
        if (properties == null) {
            return;
        }

        JsonObject food = new JsonObject();
        food.addProperty("nutrition", properties.nutrition());
        food.addProperty("saturation_modifier", properties.saturation());
        food.addProperty("always_edible", properties.canAlwaysEat());
        var remainder = stack.get(DataComponents.USE_REMAINDER);
        if (remainder != null) food.add("using_converts_to", context.stackJson(remainder.convertInto()));
        JsonArray effects = new JsonArray();
        var consumable = stack.get(DataComponents.CONSUMABLE);
        if (consumable != null) {
            food.addProperty("eat_duration_ticks", consumable.consumeTicks());
            for (var action : consumable.onConsumeEffects()) {
                if (!(action instanceof ApplyStatusEffectsConsumeEffect possibleEffect)) continue;
                for (MobEffectInstance instance : possibleEffect.effects()) {
                    JsonObject effect = new JsonObject();
                    instance.getEffect().unwrapKey().ifPresent(key -> effect.addProperty("effect", key.location().toString()));
                    effect.addProperty("probability", possibleEffect.probability());
                    effect.addProperty("duration_ticks", instance.getDuration());
                    effect.addProperty("amplifier", instance.getAmplifier());
                    effect.addProperty("ambient", instance.isAmbient());
                    effect.addProperty("visible", instance.isVisible());
                    effect.addProperty("show_icon", instance.showIcon());
                    effects.add(effect);
                }
            }
        }
        food.add("effects", effects);
        json.add("food", food);
    }

    private static LinkedHashSet<String> classifyItem(Item item, ItemStack stack, Collection<String> itemTags) {
        LinkedHashSet<String> types = new LinkedHashSet<>();
        if (item instanceof BlockItem) types.add("block_item");
        if (item instanceof PickaxeItem) types.add("pickaxe");
        if (item instanceof AxeItem) types.add("axe");
        if (item instanceof ShovelItem) types.add("shovel");
        if (item instanceof HoeItem) types.add("hoe");
        if (item instanceof SwordItem) types.add("sword");
        if (item instanceof ShearsItem) types.add("shears");
        if (item instanceof BowItem) types.add("bow");
        if (item instanceof CrossbowItem) types.add("crossbow");
        if (item instanceof TridentItem) types.add("trident");
        if (item instanceof FishingRodItem) types.add("fishing_rod");
        if (item instanceof ShieldItem) types.add("shield");
        if (item instanceof ArmorItem) types.add("armor");
        if (stack.has(DataComponents.GLIDER)) types.add("elytra");
        if (item instanceof ProjectileWeaponItem) types.add("projectile_weapon");
        if (item instanceof DiggerItem) types.add("mining_tool");
        if (item instanceof DiggerItem || item instanceof SwordItem) types.add("tiered");
        if (stack.has(DataComponents.FOOD)) types.add("food");
        if (stack.isDamageableItem()) types.add("damageable");

        for (String tag : itemTags) {
            String path = resourcePath(tag);
            int toolsIndex = path.indexOf("tools/");
            if (toolsIndex >= 0 && toolsIndex + 6 < path.length()) {
                String taggedType = path.substring(toolsIndex + 6);
                int slash = taggedType.indexOf('/');
                if (slash >= 0) {
                    taggedType = taggedType.substring(0, slash);
                }
                types.add(normalizeToolName(taggedType));
            }
        }
        return types;
    }

    private static String primaryType(Set<String> types) {
        List<String> priority = List.of(
            "pickaxe", "axe", "shovel", "hoe", "sword", "bow", "crossbow", "trident",
            "shears", "fishing_rod", "shield", "armor", "elytra", "block_item", "food",
            "projectile_weapon", "mining_tool", "tiered", "damageable"
        );
        for (String candidate : priority) {
            if (types.contains(candidate)) {
                return candidate;
            }
        }
        return types.iterator().next();
    }

    private static boolean isToolType(String type) {
        return Set.of(
            "pickaxe", "axe", "shovel", "hoe", "sword", "bow", "crossbow", "trident",
            "shears", "fishing_rod", "mining_tool", "projectile_weapon"
        ).contains(type);
    }

    private static JsonObject attributeModifier(Holder<Attribute> attribute, AttributeModifier modifier) {
        JsonObject json = new JsonObject();
        json.addProperty("attribute", attributeId(attribute));
        json.addProperty("id", modifier.id().toString());
        json.addProperty("name", modifier.id().toString());
        json.addProperty("amount", modifier.amount());
        json.addProperty("operation", modifier.operation().getSerializedName());
        json.addProperty("operation_id", modifier.operation().id());
        return json;
    }

    private static String attributeId(Holder<Attribute> attribute) {
        return attribute.unwrapKey()
            .map(key -> key.location().toString())
            .orElseGet(() -> String.valueOf(BuiltInRegistries.ATTRIBUTE.getKey(attribute.value())));
    }

    private static void addModifierSummary(
        JsonObject target,
        String name,
        Collection<AttributeModifier> modifiers
    ) {
        if (modifiers.isEmpty()) {
            return;
        }
        double addition = modifiers.stream()
            .filter(modifier -> modifier.operation() == AttributeModifier.Operation.ADD_VALUE)
            .mapToDouble(AttributeModifier::amount)
            .sum();
        target.addProperty(name, addition);
    }

    static double equippedValue(Holder<Attribute> attribute, double playerBase, Collection<AttributeModifier> modifiers) {
        if (modifiers.isEmpty()) {
            return attribute.value().sanitizeValue(playerBase);
        }
        AttributeInstance equipped = new AttributeInstance(attribute, ignored -> {});
        equipped.setBaseValue(playerBase);
        for (AttributeModifier modifier : modifiers) {
            equipped.removeModifier(modifier.id());
            equipped.addTransientModifier(modifier);
        }
        return equipped.getValue();
    }

    private static String vanillaTierId(ToolMaterial tier) {
        if (tier == ToolMaterial.WOOD) return "minecraft:wood";
        if (tier == ToolMaterial.STONE) return "minecraft:stone";
        if (tier == ToolMaterial.IRON) return "minecraft:iron";
        if (tier == ToolMaterial.DIAMOND) return "minecraft:diamond";
        if (tier == ToolMaterial.NETHERITE) return "minecraft:netherite";
        if (tier == ToolMaterial.GOLD) return "minecraft:gold";
        return null;
    }

    private record AttributeEntry(Holder<Attribute> attribute, AttributeModifier modifier) {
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
