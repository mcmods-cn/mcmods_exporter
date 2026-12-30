package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportFiles;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import cn.mcmod.wiki.exporter.util.JsonFiles;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonWriter;
import dev.architectury.platform.Mod;
import dev.architectury.platform.Platform;
import net.minecraft.client.KeyMapping;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;

import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

public final class RegistryDataStage implements ExportStage {
    public static final String ID = "registry_data";
    private static final String KEY_MAPPINGS = "key_mappings";
    private final Deque<RegistryDump<?>> registries = new ArrayDeque<>();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public void start(ExportContext context) {
        // All access to game objects stays on the client thread. Reuse the full item
        // order for spawn eggs and breeding items even in a namespace-limited export.
        var items = sortedEntries(BuiltInRegistries.ITEM);
        var vanillaMappings = vanillaKeyMappings(context.minecraft().options);
        context.report().addCount(ID, "registry_sections_failed", 0);
        registries.add(registryDump(context, "items", () -> items, (id, item) -> itemJson(context, id, item)));
        registries.add(registryDump(context, "blocks", () -> sortedEntries(BuiltInRegistries.BLOCK),
            (id, block) -> blockJson(context, id, block)));
        registries.add(new RegistryDump<>("entity_types", () -> entityEntries(context, items),
            entity -> entityJson(context, entity.id(), entity.type(), entity.spawnEggs(), items)));
        registries.add(registryDump(context, "mob_effects", () -> sortedEntries(BuiltInRegistries.MOB_EFFECT),
            (id, effect) -> effectJson(context, id, effect)));
        registries.add(registryDump(context, "enchantments", () ->
            sortedEntries(context.minecraft().level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)),
            (id, enchantment) -> enchantmentJson(context, id, enchantment)));
        registries.add(registryDump(context, "fluids", () -> sortedEntries(BuiltInRegistries.FLUID),
            (id, fluid) -> fluidJson(context, id, fluid)));
        registries.add(new RegistryDump<>(KEY_MAPPINGS,
            () -> List.of(context.minecraft().options.keyMappings).stream()
                .sorted(Comparator.comparing(KeyMapping::getName)).toList(),
            mapping -> keyMappingJson(context, mapping, vanillaMappings.contains(mapping))));
        registries.add(new RegistryDump<>("mods",
            () -> Platform.getMods().stream().sorted(Comparator.comparing(Mod::getModId)).toList(),
            mod -> modJson(context, mod)));
    }

    @Override
    public StageResult step(ExportContext context) throws IOException {
        RegistryDump<?> registry = registries.peekFirst();
        if (registry == null) {
            return StageResult.DONE;
        }
        // Capture uses a snapshot iterator. An unsupported entry has already
        // advanced it, while failure to obtain the snapshot skips this section.
        try {
            if (registry.captureNext()) {
                return StageResult.MORE_WORK;
            }
        } catch (Throwable failure) {
            context.report().error(ID, registry.name, failure);
            if (registry.remaining == null) {
                registries.removeFirst();
                context.report().addCount(ID, "registry_sections_failed", 1);
            } else {
                context.report().addCount(ID, registry.name + "_entries_failed", 1);
            }
            return StageResult.MORE_WORK;
        }
        // Publication failures must reach the job and trigger staging cleanup.
        if (writeRegistry(context, registry)) {
            return StageResult.MORE_WORK;
        }
        registries.removeFirst();
        return registries.isEmpty() ? StageResult.DONE : StageResult.MORE_WORK;
    }

    @Override
    public void discard() throws IOException {
        RegistryDump<?> registry = registries.peekFirst();
        try {
            if (registry != null) {
                registry.discard();
            }
        } finally {
            registries.clear();
        }
    }

    private static <T> List<Map.Entry<ResourceKey<T>, T>> sortedEntries(Registry<T> registry) {
        return registry.entrySet().stream()
            .sorted(Comparator.comparing(entry -> entry.getKey().location().toString()))
            .toList();
    }

    private static <T> RegistryDump<Map.Entry<ResourceKey<T>, T>> registryDump(
        ExportContext context,
        String name,
        Supplier<List<Map.Entry<ResourceKey<T>, T>>> entries,
        BiFunction<ResourceLocation, T, JsonObject> extract
    ) {
        return new RegistryDump<>(name, entries, entry -> {
            ResourceLocation id = entry.getKey().location();
            return context.matches(id) ? extract.apply(id, entry.getValue()) : null;
        });
    }

    private static JsonObject itemJson(ExportContext context, ResourceLocation id, Item item) {
        ItemStack stack = item.getDefaultInstance();
        JsonObject json = baseNamed(context, id, item.getDescriptionId());
        json.addProperty("max_stack_size", stack.getMaxStackSize());
        json.addProperty("max_damage", stack.getMaxDamage());
        json.addProperty("edible", stack.has(DataComponents.FOOD));
        json.addProperty("rarity", stack.getRarity().name().toLowerCase(Locale.ROOT));
        try {
            RegistryPropertyExtractor.addItemProperties(context, json, item, stack);
        } catch (RuntimeException throwable) {
            context.report().error(ID, id + ":properties", throwable);
        }
        addLocalizedTooltips(context, json, stack);
        var customData = stack.get(DataComponents.CUSTOM_DATA);
        if (customData != null && !customData.isEmpty()) {
            json.addProperty("default_nbt_snbt", customData.copyTag().toString());
        }
        context.addComponents(json, "default_components", stack.getComponentsPatch(), id);
        Block block = Block.byItem(item);
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(block);
        if (blockId != null && block != net.minecraft.world.level.block.Blocks.AIR) {
            json.addProperty("block", blockId.toString());
        }
        return json;
    }

    private static JsonObject blockJson(ExportContext context, ResourceLocation id, Block block) {
        BlockState state = block.defaultBlockState();
        JsonObject json = baseNamed(context, id, block.getDescriptionId());
        json.addProperty("air", state.isAir());
        json.addProperty("can_occlude", state.canOcclude());
        json.addProperty("render_shape", state.getRenderShape().name().toLowerCase(Locale.ROOT));
        json.addProperty("has_block_entity", block instanceof EntityBlock);
        try {
            RegistryPropertyExtractor.addBlockProperties(json, block, state);
        } catch (RuntimeException throwable) {
            context.report().error(ID, id + ":properties", throwable);
        }
        Item item = block.asItem();
        if (item != Items.AIR) {
            json.addProperty("item", BuiltInRegistries.ITEM.getKey(item).toString());
        }
        JsonObject properties = new JsonObject();
        JsonObject defaultState = new JsonObject();
        for (Property<?> property : block.getStateDefinition().getProperties()) {
            JsonArray values = new JsonArray();
            property.getPossibleValues().forEach(value -> values.add(String.valueOf(value)));
            properties.add(property.getName(), values);
            defaultState.addProperty(property.getName(), stateValue(state, property));
        }
        json.add("state_properties", properties);
        json.add("default_state", defaultState);
        return json;
    }

    private static JsonObject entityJson(
        ExportContext context,
        ResourceLocation id,
        EntityType<?> type,
        List<ResourceLocation> spawnEggs,
        List<Map.Entry<ResourceKey<Item>, Item>> items
    ) {
        JsonObject json = baseNamed(context, id, type.getDescriptionId());
        json.addProperty("category", type.getCategory().getName());
        json.addProperty("width", type.getWidth());
        json.addProperty("height", type.getHeight());
        json.addProperty("can_summon", type.canSummon());
        json.addProperty("can_serialize", type.canSerialize());
        json.addProperty("fire_immune", type.fireImmune());
        json.addProperty("client_tracking_range", type.clientTrackingRange());
        json.addProperty("update_interval", type.updateInterval());
        JsonArray eggs = new JsonArray();
        spawnEggs.forEach(egg -> eggs.add(egg.toString()));
        json.add("spawn_eggs", eggs);
        json.addProperty("spawn_egg_count", eggs.size());
        addEntityRuntimeProperties(context, id, type, json, items);
        return json;
    }

    private static JsonObject effectJson(ExportContext context, ResourceLocation id, MobEffect effect) {
        JsonObject json = baseNamed(context, id, effect.getDescriptionId());
        json.addProperty("category", effect.getCategory().name().toLowerCase(Locale.ROOT));
        json.addProperty("color_rgb", effect.getColor());
        json.addProperty("instant", effect.isInstantenous());
        json.addProperty("beneficial", effect.isBeneficial());
        json.add("effect_attribute_modifiers", effectModifiers(effect));
        return json;
    }

    private static JsonObject enchantmentJson(ExportContext context, ResourceLocation id, Enchantment enchantment) {
        var registry = context.minecraft().level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var holder = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, id));
        String translationKey = enchantment.description().getContents() instanceof TranslatableContents translatable
            ? translatable.getKey()
            : "enchantment." + id.getNamespace() + "." + id.getPath();
        JsonObject json = baseNamed(context, id, translationKey);
        json.addProperty("rarity", rarityName(enchantment.getWeight()));
        json.addProperty("rarity_weight", enchantment.getWeight());
        json.addProperty("min_level", enchantment.getMinLevel());
        json.addProperty("max_level", enchantment.getMaxLevel());
        json.addProperty("anvil_cost", enchantment.getAnvilCost());
        json.addProperty("treasure_only", holder.is(EnchantmentTags.TREASURE));
        json.addProperty("curse", holder.is(EnchantmentTags.CURSE));
        json.addProperty("tradeable", holder.is(EnchantmentTags.TRADEABLE));
        json.addProperty("discoverable", holder.is(EnchantmentTags.IN_ENCHANTING_TABLE) || holder.is(EnchantmentTags.ON_RANDOM_LOOT));
        JsonArray slots = new JsonArray();
        enchantment.definition().slots().forEach(slot -> slots.add(slot.getSerializedName()));
        json.add("slots", slots);
        enchantment.getSupportedItems().unwrapKey().ifPresent(tag -> json.addProperty("supported_items_tag", tag.location().toString()));
        json.add("supported_items", holderIds(enchantment.getSupportedItems()));
        enchantment.definition().primaryItems().ifPresent(primary -> {
            primary.unwrapKey().ifPresent(tag -> json.addProperty("primary_items_tag", tag.location().toString()));
            json.add("primary_items", holderIds(primary));
        });
        json.add("exclusive_with", holderIds(enchantment.exclusiveSet()));
        JsonArray costs = new JsonArray();
        for (int level = enchantment.getMinLevel(); level <= enchantment.getMaxLevel(); level++) {
            JsonObject cost = new JsonObject();
            cost.addProperty("level", level);
            cost.addProperty("minimum", enchantment.getMinCost(level));
            cost.addProperty("maximum", enchantment.getMaxCost(level));
            costs.add(cost);
        }
        json.add("costs", costs);
        json.addProperty("effect_component_count", enchantment.effects().size());
        return json;
    }

    private static JsonObject fluidJson(ExportContext context, ResourceLocation id, Fluid fluid) {
        FluidState state = fluid.defaultFluidState();
        if (!state.isSource()) {
            return null;
        }
        Item bucket = fluid.getBucket();
        String translationKey = firstTranslationKey(context, id);
        JsonObject json = baseNamed(context, id, translationKey);
        json.addProperty("ingredient_kind", "fluid");
        json.addProperty("source", state.isSource());
        json.addProperty("amount", state.getAmount());
        if (bucket != Items.AIR) {
            json.addProperty("bucket", BuiltInRegistries.ITEM.getKey(bucket).toString());
        }
        return json;
    }

    private static JsonObject keyMappingJson(ExportContext context, KeyMapping mapping, boolean vanilla) {
        String owner = mappingOwner(mapping.getName(), mapping.getCategory(), context.config().namespaces(), vanilla);
        if (owner == null && (!context.config().namespaces().isEmpty()
            || keyTranslationMatchesNamespaces(mapping.getName(), java.util.Collections.singleton("mcmods_exporter")))) {
            return null;
        }
        JsonObject json = new JsonObject();
        json.addProperty("id", mappingId(mapping.getName(), owner));
        if (owner != null) json.addProperty("namespace", owner);
        json.addProperty("source_mod_id", vanilla ? "minecraft" : owner == null ? "unknown" : owner);
        json.addProperty("source_detection", vanilla ? "vanilla_options_field" : "translation_key_namespace");
        json.addProperty("translation_key", mapping.getName());
        json.add("names", context.names(mapping.getName()));
        json.addProperty("category_translation_key", mapping.getCategory());
        json.add("category_names", context.names(mapping.getCategory()));
        json.addProperty("default_key", mapping.getDefaultKey().getName());
        json.addProperty("bound_key", mapping.saveString());
        json.addProperty("is_default", mapping.isDefault());
        json.addProperty("is_unbound", mapping.isUnbound());
        return json;
    }

    private static JsonObject modJson(ExportContext context, Mod mod) {
        if (!context.config().matchesNamespace(mod.getModId())) {
            return null;
        }
        JsonObject json = new JsonObject();
        json.addProperty("id", mod.getModId());
        json.addProperty("name", mod.getName());
        json.addProperty("version", mod.getVersion());
        json.addProperty("description", mod.getDescription());
        JsonArray authors = new JsonArray();
        mod.getAuthors().forEach(authors::add);
        json.add("authors", authors);
        JsonArray licenses = new JsonArray();
        if (mod.getLicense() != null) {
            mod.getLicense().forEach(licenses::add);
        }
        json.add("licenses", licenses);
        mod.getHomepage().ifPresent(value -> json.addProperty("homepage", value));
        mod.getSources().ifPresent(value -> json.addProperty("sources", value));
        mod.getIssueTracker().ifPresent(value -> json.addProperty("issues", value));
        mod.getLogoFile(256).ifPresent(value -> json.addProperty("logo", value));
        return json;
    }

    private static JsonObject baseNamed(ExportContext context, ResourceLocation id, String translationKey) {
        JsonObject json = new JsonObject();
        json.addProperty("id", id.toString());
        json.addProperty("namespace", id.getNamespace());
        json.addProperty("path", id.getPath());
        json.addProperty("translation_key", translationKey);
        json.add("names", context.names(translationKey));
        return json;
    }

    private static void addLocalizedTooltips(ExportContext context, JsonObject json, ItemStack stack) {
        try {
            List<Component> lines = stack.getTooltipLines(Item.TooltipContext.of(context.minecraft().level), context.minecraft().player, TooltipFlag.NORMAL);
            JsonObject localized = new JsonObject();
            for (String language : context.languages()) {
                JsonArray values = new JsonArray();
                for (Component line : lines) {
                    values.add(context.localize(line, language));
                }
                localized.add(language, values);
            }
            json.add("tooltips", localized);
            json.addProperty("tooltip_context", "default_stack_normal");
        } catch (Throwable throwable) {
            context.report().error(ID, stack.getItem().getDescriptionId() + ":tooltips", throwable);
        }
    }

    private static List<EntityEntry> entityEntries(ExportContext context, List<Map.Entry<ResourceKey<Item>, Item>> items) {
        Map<EntityType<?>, List<ResourceLocation>> spawnEggs = new LinkedHashMap<>();
        for (var entry : items) {
            if (entry.getValue() instanceof SpawnEggItem egg) {
                try {
                    EntityType<?> type = egg.getType(context.minecraft().level.registryAccess(), egg.getDefaultInstance());
                    spawnEggs.computeIfAbsent(type, ignored -> new ArrayList<>()).add(entry.getKey().location());
                } catch (Throwable failure) {
                    context.report().error(ID, entry.getKey().location(), failure);
                }
            }
        }
        return sortedEntries(BuiltInRegistries.ENTITY_TYPE).stream()
            .filter(entry -> context.matches(entry.getKey().location()))
            .map(entry -> new EntityEntry(entry.getKey().location(), entry.getValue(),
                spawnEggs.getOrDefault(entry.getValue(), List.of())))
            .toList();
    }

    private static void addEntityRuntimeProperties(
        ExportContext context,
        ResourceLocation id,
        EntityType<?> type,
        JsonObject json,
        List<Map.Entry<ResourceKey<Item>, Item>> items
    ) {
        if (context.minecraft().level == null) {
            json.addProperty("runtime_properties_available", false);
            return;
        }
        Entity entity = null;
        try {
            entity = type.create(context.minecraft().level, EntitySpawnReason.COMMAND);
            if (entity == null) {
                json.addProperty("runtime_properties_available", false);
                return;
            }
            json.addProperty("runtime_properties_available", true);
            json.addProperty("eye_height", entity.getEyeHeight());
            json.addProperty("max_air_supply", entity.getMaxAirSupply());
            json.addProperty("living", entity instanceof LivingEntity);
            json.addProperty("mob", entity instanceof Mob);
            json.addProperty("animal", entity instanceof Animal);
            json.addProperty("ageable", entity instanceof AgeableMob);
            json.addProperty("tamable", entity instanceof TamableAnimal);
            json.addProperty("hostile", entity instanceof Enemy || type.getCategory() == MobCategory.MONSTER);
            json.addProperty("water_animal", entity instanceof WaterAnimal);
            if (entity instanceof Animal animal) {
                JsonArray breedingItems = new JsonArray();
                items.stream()
                    .filter(itemEntry -> {
                        try {
                            return animal.isFood(itemEntry.getValue().getDefaultInstance());
                        } catch (Throwable failure) {
                            ExportReport.rethrowFatal(failure);
                            return false;
                        }
                    })
                    .forEach(itemEntry -> breedingItems.add(itemEntry.getKey().location().toString()));
                json.add("breeding_items", breedingItems);
            }
            if (entity instanceof LivingEntity living) {
                json.addProperty("mob_type", mobTypeName(living));
                json.addProperty("max_health", living.getMaxHealth());
                json.addProperty("armor_value", living.getArmorValue());
                living.getLootTable().ifPresent(key -> json.addProperty("default_loot_table", key.location().toString()));
                JsonArray attributes = new JsonArray();
                BuiltInRegistries.ATTRIBUTE.entrySet().stream()
                    .sorted(Comparator.comparing(entry -> entry.getKey().location().toString()))
                    .forEach(entry -> {
                        AttributeInstance instance = living.getAttribute(BuiltInRegistries.ATTRIBUTE.wrapAsHolder(entry.getValue()));
                        if (instance == null) {
                            return;
                        }
                        JsonObject attribute = new JsonObject();
                        attribute.addProperty("attribute", entry.getKey().location().toString());
                        attribute.addProperty("base_value", instance.getBaseValue());
                        attribute.addProperty("default_value", instance.getValue());
                        attributes.add(attribute);
                    });
                json.add("default_attributes", attributes);
                JsonArray equipment = new JsonArray();
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    ItemStack stack = living.getItemBySlot(slot);
                    if (stack.isEmpty()) {
                        continue;
                    }
                    JsonObject equipped = context.stackJson(stack);
                    equipped.addProperty("slot", slot.getName());
                    equipment.add(equipped);
                }
                json.add("default_equipment", equipment);
            }
        } catch (Throwable throwable) {
            json.addProperty("runtime_properties_available", false);
            context.report().error(ID, id + ":runtime_properties", throwable);
        } finally {
            if (entity != null) {
                entity.discard();
            }
        }
    }

    private static String mobTypeName(LivingEntity living) {
        if (living.getType().is(EntityTypeTags.UNDEAD)) return "undead";
        if (living.getType().is(EntityTypeTags.ARTHROPOD)) return "arthropod";
        if (living.getType().is(EntityTypeTags.ILLAGER)) return "illager";
        if (living.getType().is(EntityTypeTags.AQUATIC)) return "water";
        return "undefined";
    }

    private static JsonArray effectModifiers(MobEffect effect) {
        Map<String, AttributeModifier> amplifierOne = new LinkedHashMap<>();
        effect.createModifiers(1, (attribute, modifier) -> amplifierOne.put(modifierKey(attribute, modifier), modifier));
        List<EffectModifier> amplifierZero = new ArrayList<>();
        effect.createModifiers(0, (attribute, modifier) -> amplifierZero.add(new EffectModifier(attribute, modifier)));
        amplifierZero.sort(Comparator.comparing(value -> modifierKey(value.attribute(), value.modifier())));
        JsonArray output = new JsonArray();
        for (EffectModifier value : amplifierZero) {
            AttributeModifier modifier = value.modifier();
            AttributeModifier levelOne = amplifierOne.get(modifierKey(value.attribute(), modifier));
            JsonObject json = new JsonObject();
            json.addProperty("attribute", value.attribute().unwrapKey().map(key -> key.location().toString()).orElse("unregistered:unknown"));
            json.addProperty("uuid", modifier.id().toString());
            json.addProperty("operation", modifier.operation().getSerializedName());
            json.addProperty("base_amount", modifier.amount());
            json.addProperty("amount_at_amplifier_0", modifier.amount());
            if (levelOne != null) {
                json.addProperty("amount_at_amplifier_1", levelOne.amount());
            }
            output.add(json);
        }
        return output;
    }

    private static String modifierKey(Holder<?> attribute, AttributeModifier modifier) {
        return attribute.unwrapKey().map(key -> key.location().toString()).orElse("unregistered") + "#" + modifier.id();
    }

    private static String rarityName(int weight) {
        if (weight >= 10) return "common";
        if (weight >= 5) return "uncommon";
        if (weight >= 2) return "rare";
        return "very_rare";
    }

    private static JsonArray holderIds(Iterable<? extends Holder<?>> holders) {
        List<String> ids = new ArrayList<>();
        for (Holder<?> holder : holders) {
            holder.unwrapKey().ifPresent(key -> ids.add(key.location().toString()));
        }
        ids.sort(String::compareTo);
        JsonArray output = new JsonArray();
        ids.forEach(output::add);
        return output;
    }

    private record EffectModifier(Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute, AttributeModifier modifier) {
    }

    static boolean keyTranslationMatchesNamespaces(String translationKey, Iterable<String> namespaces) {
        String normalized = translationKey.toLowerCase(Locale.ROOT);
        String[] parts = normalized.split("[^a-z0-9_]+", -1);
        for (String namespace : namespaces) {
            for (String part : parts) {
                if (part.equals(namespace)) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean keyMappingMatchesSelection(String name, String category, Iterable<String> namespaces, boolean vanilla) {
        return mappingOwner(name, category, namespaces, vanilla) != null;
    }

    static String mappingOwner(String name, String category, Iterable<String> namespaces, boolean vanilla) {
        if (vanilla) {
            for (String namespace : namespaces) {
                if ("minecraft".equals(namespace)) return namespace;
            }
            return null;
        }
        // A direct binding prefix takes precedence over a shared category.
        for (String owner : namespaces) {
            if (hasOwnerPrefix(name, owner)) return owner;
        }
        for (String key : new String[] {name, category}) {
            for (String owner : namespaces) {
                if (keyTranslationMatchesNamespaces(key, java.util.Collections.singleton(owner))) return owner;
            }
        }
        return null;
    }

    private static boolean hasOwnerPrefix(String name, String owner) {
        return name.startsWith(owner + ".") || name.startsWith("key." + owner + ".");
    }

    static String mappingId(String name, String owner) {
        if (owner == null || hasOwnerPrefix(name, owner)) return name;
        return owner + "." + name;
    }

    private static Set<KeyMapping> vanillaKeyMappings(Object options) {
        Set<KeyMapping> mappings = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Class<?> type = options.getClass(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (!KeyMapping.class.isAssignableFrom(field.getType())) {
                    continue;
                }
                try {
                    if (field.trySetAccessible()) {
                        Object value = field.get(options);
                        if (value instanceof KeyMapping mapping) {
                            mappings.add(mapping);
                        }
                    }
                } catch (RuntimeException | IllegalAccessException ignored) {
                    // A loader may restrict reflection. Namespaced mod bindings still remain exportable.
                }
            }
        }
        return mappings;
    }

    private static String firstTranslationKey(ExportContext context, ResourceLocation id) {
        List<String> candidates = List.of(
            "fluid." + id.getNamespace() + "." + id.getPath().replace('/', '.'),
            "block." + id.getNamespace() + "." + id.getPath().replace('/', '.')
        );
        for (String candidate : candidates) {
            if (context.names(candidate).size() > 0) {
                return candidate;
            }
        }
        return candidates.get(0);
    }

    private static <T extends Comparable<T>> String stateValue(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    private static boolean writeRegistry(ExportContext context, RegistryDump<?> registry) throws IOException {
        if (registry.writeNext(context.root())) {
            return true;
        }
        context.report().addCount(ID, registry.name, registry.included);
        if (KEY_MAPPINGS.equals(registry.name)) {
            context.report().addCount(ID, "key_mappings_excluded", registry.excluded);
        }
        return false;
    }

    private record EntityEntry(ResourceLocation id, EntityType<?> type, List<ResourceLocation> spawnEggs) { }

    static final class RegistryDump<T> {
        private final String name;
        private final Supplier<List<T>> source;
        private final Function<T, JsonObject> extract;
        private final Deque<JsonObject> entries = new ArrayDeque<>();
        private Iterator<T> remaining;
        private int included;
        private int excluded;
        private ExportFiles.StagedWrite output;
        private BufferedWriter stream;
        private JsonWriter writer;

        RegistryDump(String name, Supplier<List<T>> source, Function<T, JsonObject> extract) {
            this.name = name;
            this.source = source;
            this.extract = extract;
        }

        boolean captureNext() {
            if (remaining == null) {
                remaining = source.get().iterator();
                return true;
            }
            if (!remaining.hasNext()) {
                return false;
            }
            JsonObject row = extract.apply(remaining.next());
            if (row == null) {
                excluded++;
            } else {
                entries.addLast(row);
                included++;
            }
            return true;
        }

        boolean writeNext(Path root) throws IOException {
            if (output == null) {
                Path target = ExportPaths.safeResolve(root, "registries/" + name + ".json");
                output = ExportFiles.stage(target);
                stream = Files.newBufferedWriter(output.temporary(), StandardCharsets.UTF_8);
                writer = JsonFiles.GSON.newJsonWriter(stream);
                writer.beginObject();
                writer.name("schema_version").value("mcmods-registry/v1");
                writer.name("registry").value(name);
                writer.name("count").value(included);
                writer.name("entries").beginArray();
                return true;
            }
            if (!entries.isEmpty()) {
                JsonFiles.GSON.toJson(entries.removeFirst(), writer);
                return true;
            }
            writer.endArray().endObject();
            writer.close();
            stream = null;
            writer = null;
            output.commit();
            output = null;
            return false;
        }

        void discard() throws IOException {
            // A cancelled document is incomplete. Close its underlying stream directly.
            try (ExportFiles.StagedWrite abandoned = output; BufferedWriter unclosed = stream) {
                output = null;
                stream = null;
                writer = null;
            }
        }
    }
}
