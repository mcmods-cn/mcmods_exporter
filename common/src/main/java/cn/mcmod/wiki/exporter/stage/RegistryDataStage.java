package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import cn.mcmod.wiki.exporter.util.ExportFiles;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import cn.mcmod.wiki.exporter.util.JsonFiles;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.stream.JsonWriter;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.*;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.*;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ModMetadata;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import org.lwjgl.input.Keyboard;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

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
        java.util.Set<KeyBinding> vanillaMappings = vanillaKeyMappings(context.minecraft().gameSettings);
        add(context, "items", () -> itemRows(context, false), row -> itemJson(context, row.getKey(), row.getValue()));
        add(context, "blocks", () -> itemRows(context, true), row -> blockJson(context, row.getKey(), row.getValue()));
        add(context, "entity_types", () -> selected(context, ForgeRegistries.ENTITIES.getKeys()), id ->
            entityJson(context, id, ForgeRegistries.ENTITIES.getValue(id)));
        add(context, "mob_effects", () -> selected(context, ForgeRegistries.POTIONS.getKeys()), id -> {
            net.minecraft.potion.Potion effect = ForgeRegistries.POTIONS.getValue(id);
            JsonObject json = baseNamed(context, id, effect.getName());
            json.addProperty("category", effect.isBadEffect() ? "harmful" : effect.isBeneficial() ? "beneficial" : "neutral");
            json.addProperty("beneficial", effect.isBeneficial());
            json.addProperty("instant", effect.isInstant());
            json.addProperty("color_rgb", effect.getLiquidColor());
            JsonArray modifiers = new JsonArray();
            effect.getAttributeModifierMap().forEach((key, modifier) -> {
                JsonObject value = RegistryPropertyExtractor.attribute(key.getName(), modifier);
                value.addProperty("uuid", modifier.getID().toString());
                value.addProperty("base_amount", modifier.getAmount());
                value.addProperty("amount_at_amplifier_0", effect.getAttributeModifierAmount(0, modifier));
                value.addProperty("amount_at_amplifier_1", effect.getAttributeModifierAmount(1, modifier));
                modifiers.add(value);
            });
            json.add("effect_attribute_modifiers", modifiers);
            return json;
        });
        add(context, "enchantments", () -> selected(context, ForgeRegistries.ENCHANTMENTS.getKeys()), id -> {
            net.minecraft.enchantment.Enchantment e = ForgeRegistries.ENCHANTMENTS.getValue(id);
            JsonObject json = baseNamed(context, id, e.getName());
            if (e.type != null) json.addProperty("category", e.type.name().toLowerCase(Locale.ROOT));
            json.addProperty("rarity", e.getRarity().name().toLowerCase(Locale.ROOT));
            json.addProperty("rarity_weight", e.getRarity().getWeight());
            json.addProperty("min_level", e.getMinLevel());
            json.addProperty("max_level", e.getMaxLevel());
            json.addProperty("treasure_only", e.isTreasureEnchantment());
            json.addProperty("curse", e.isCurse());
            return json;
        });
        add(context, "fluids", () -> new ArrayList<>(new TreeMap<>(FluidRegistry.getRegisteredFluids()).values()), fluid -> {
            ResourceLocation id = ClassicStacks.fluidId(fluid);
            if (!context.matches(id)) return null;
            JsonObject json = baseNamed(context, id, fluidKey(context, fluid));
            json.addProperty("ingredient_kind", "fluid");
            json.addProperty("source", true);
            json.addProperty("amount", Fluid.BUCKET_VOLUME);
            json.addProperty("density", fluid.getDensity());
            json.addProperty("temperature", fluid.getTemperature());
            json.addProperty("viscosity", fluid.getViscosity());
            json.addProperty("gaseous", fluid.isGaseous());
            if (fluid.getBlock() != null) json.addProperty("block", fluid.getBlock().getRegistryName().toString());
            return json;
        });
        add(context, KEY_MAPPINGS, () -> Arrays.stream(context.minecraft().gameSettings.keyBindings)
            .sorted(Comparator.comparing(KeyBinding::getKeyDescription)).collect(Collectors.toList()), mapping -> {
            String key = mapping.getKeyDescription(), category = mapping.getKeyCategory();
            boolean vanilla = vanillaMappings.contains(mapping);
            String owner = mappingOwner(key, category, context.config().namespaces(), vanilla);
            if (owner == null && (!context.config().namespaces().isEmpty()
                || keyTranslationMatchesNamespaces(key, ImmutableList.of("mcmods_exporter")))) return null;
            JsonObject row = new JsonObject();
            row.addProperty("id", mappingId(key, owner));
            if (owner != null) row.addProperty("namespace", owner);
            row.addProperty("translation_key", key);
            row.add("names", context.names(key));
            row.addProperty("category_translation_key", category);
            row.add("category_names", context.names(category));
            row.addProperty("default_key", keyName(mapping.getKeyCodeDefault()));
            row.addProperty("bound_key", keyName(mapping.getKeyCode()));
            row.addProperty("is_default", mapping.getKeyCode() == mapping.getKeyCodeDefault());
            row.addProperty("is_unbound", mapping.getKeyCode() == 0);
            return row;
        });
        add(context, "mods", () -> new ArrayList<>(new TreeMap<>(Loader.instance().getIndexedModList()).values()), mod -> {
            if (!context.config().matchesNamespace(mod.getModId())) return null;
            JsonObject row = new JsonObject();
            row.addProperty("id", mod.getModId());
            row.addProperty("name", mod.getName());
            row.addProperty("version", mod.getVersion());
            ModMetadata meta = mod.getMetadata();
            if (meta != null) {
                row.addProperty("description", meta.description);
                row.addProperty("homepage", meta.url);
                row.addProperty("logo", meta.logoFile);
                JsonArray authors = new JsonArray();
                if (meta.authorList != null) meta.authorList.forEach(authors::add);
                row.add("authors", authors);
            }
            return row;
        });
    }

    static String fluidKey(ExportContext context, Fluid fluid) {
        String key = fluid.getUnlocalizedName();
        if (context.names(key).size() > 0) return key;
        if (fluid.getBlock() != null) {
            String blockKey = fluid.getBlock().getTranslationKey() + ".name";
            if (context.names(blockKey).size() > 0) return blockKey;
        }
        return key;
    }

    private static String keyName(int code) {
        return code < 0 ? "mouse." + (code + 101) : code < Keyboard.KEYBOARD_SIZE ? String.valueOf(Keyboard.getKeyName(code)) : Integer.toString(code);
    }

    private <T> void add(ExportContext context, String name, Supplier<List<T>> source, Function<T,JsonObject> row) {
        registries.add(new RegistryDump<>(name, source, value -> {
            try { return row.apply(value); }
            catch (Throwable failure) { context.report().error(ID, name, failure); return null; }
        }));
    }

    static List<ResourceLocation> selected(ExportContext context, Collection<ResourceLocation> keys) {
        return keys.stream().filter(context::matches).sorted(Comparator.comparing(ResourceLocation::toString)).collect(Collectors.toList());
    }

    static List<Map.Entry<ResourceLocation,ItemStack>> itemRows(ExportContext context, boolean blocks) {
        Map<ResourceLocation,ItemStack> rows = new TreeMap<>(Comparator.comparing(ResourceLocation::toString));
        for (ResourceLocation id : selected(context, blocks ? ForgeRegistries.BLOCKS.getKeys() : ForgeRegistries.ITEMS.getKeys())) {
            try {
                if (blocks) rows.putAll(context.stacks().blockVariants(id));
                else {
                    Item item = ForgeRegistries.ITEMS.getValue(id);
                    if (item == null || item == Items.AIR) rows.put(id, ItemStack.EMPTY);
                    else rows.putAll(context.stacks().variants(item));
                }
            } catch (Throwable failure) { context.report().error(ID, id, failure); }
        }
        return new ArrayList<>(rows.entrySet());
    }

    @Override
    public StageResult step(ExportContext context) throws IOException {
        RegistryDump<?> registry = registries.peekFirst();
        if (registry == null) {
            return StageResult.DONE;
        }
        if (registry.captureNext() || writeRegistry(context, registry)) {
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

    private static JsonObject itemJson(ExportContext context, ResourceLocation id, ItemStack stack) {
        Item item = stack.getItem();
        JsonObject json = baseNamed(context, id, item.getTranslationKey(stack) + ".name");
        json.addProperty("registry_id", item.getRegistryName().toString());
        json.addProperty("metadata", stack.getItemDamage());
        json.addProperty("has_subtypes", item.getHasSubtypes());
        json.addProperty("max_stack_size", Math.max(1, stack.getMaxStackSize()));
        json.addProperty("max_damage", Math.max(0, stack.getMaxDamage()));
        json.addProperty("edible", item instanceof ItemFood);
        json.addProperty("rarity", stack.getRarity().name().toLowerCase(Locale.ROOT));
        if (stack.hasTagCompound()) json.addProperty("default_nbt_snbt", stack.getTagCompound().toString());
        Block block = Block.getBlockFromItem(item);
        if (block != Blocks.AIR) json.addProperty("block", block.getRegistryName() +
            id.getPath().substring(item.getRegistryName().getPath().length()));
        try { RegistryPropertyExtractor.addItemProperties(json, item, stack); }
        catch (Throwable failure) { context.report().error(ID, id, failure); }
        if (!stack.isEmpty()) {
            try {
                String language = context.minecraft().gameSettings.language.toLowerCase(Locale.ROOT);
                json.getAsJsonObject("names").addProperty(language, stack.getDisplayName());
                JsonObject tooltips = new JsonObject();
                JsonArray lines = new JsonArray();
                stack.getTooltip(context.minecraft().player, ITooltipFlag.TooltipFlags.NORMAL).forEach(lines::add);
                tooltips.add(language, lines);
                json.add("tooltips", tooltips);
                json.addProperty("tooltip_context", "default_stack_normal");
            } catch (Throwable failure) { context.report().error(ID, id, failure); }
        }
        return json;
    }

    private static JsonObject blockJson(ExportContext context, ResourceLocation id, ItemStack stack) {
        ResourceLocation base = new ResourceLocation(id.getNamespace(), id.getPath().split("/__meta/", 2)[0]);
        Block block = ForgeRegistries.BLOCKS.getValue(base);
        IBlockState state = block.getDefaultState();
        JsonObject json = baseNamed(context, id, (stack.isEmpty() ? block.getTranslationKey() : stack.getTranslationKey()) + ".name");
        json.addProperty("registry_id", base.toString());
        if (!stack.isEmpty()) {
            json.addProperty("metadata", stack.getItemDamage());
            json.addProperty("item", context.stacks().id(stack).toString());
            try { state = block.getStateFromMeta(stack.getMetadata()); }
            catch (Throwable failure) { context.report().error(ID, id, failure); }
            json.add("block_tags", TagStage.tags(stack));
        }
        json.addProperty("air", block == Blocks.AIR);
        json.addProperty("has_block_entity", block.hasTileEntity(state));
        json.addProperty("can_occlude", state.isOpaqueCube());
        json.addProperty("render_shape", state.getRenderType().name().toLowerCase(Locale.ROOT));
        JsonObject properties = new JsonObject(), defaults = new JsonObject();
        for (net.minecraft.block.properties.IProperty<?> property : state.getPropertyKeys()) {
            JsonArray possible = new JsonArray();
            property.getAllowedValues().forEach(value -> possible.add(String.valueOf(value)));
            properties.add(property.getName(), possible);
            defaults.addProperty(property.getName(), String.valueOf(state.getValue(property)));
        }
        json.add("state_properties", properties);
        json.add("default_state", defaults);
        try { RegistryPropertyExtractor.addBlockProperties(context, json, block, state); }
        catch (Throwable failure) { context.report().error(ID, id, failure); }
        return json;
    }

    private static JsonObject entityJson(ExportContext context, ResourceLocation id, EntityEntry type) {
        JsonObject json = baseNamed(context, id, "entity." + type.getName() + ".name");
        JsonArray eggs = new JsonArray();
        if (type.getEgg() != null) {
            ItemStack egg = new ItemStack(Items.SPAWN_EGG);
            ItemMonsterPlacer.applyEntityIdToItemStack(egg, id);
            eggs.add(context.stacks().id(egg).toString());
        }
        json.add("spawn_eggs", eggs);
        json.addProperty("spawn_egg_count", eggs.size());
        try {
            Entity entity = type.newInstance(context.minecraft().world);
            json.addProperty("width", entity.width);
            json.addProperty("height", entity.height);
            json.addProperty("eye_height", entity.getEyeHeight());
            json.addProperty("fire_immune", entity.isImmuneToFire());
            json.addProperty("living", entity instanceof EntityLivingBase);
            json.addProperty("mob", entity instanceof EntityLiving);
            json.addProperty("hostile", entity instanceof IMob);
            json.addProperty("animal", entity instanceof EntityAnimal);
            json.addProperty("ageable", entity instanceof EntityAgeable);
            if (entity instanceof EntityLivingBase) {
                EntityLivingBase living = (EntityLivingBase) entity;
                json.addProperty("max_health", living.getMaxHealth());
                json.addProperty("armor_value", living.getTotalArmorValue());
                JsonArray attributes = new JsonArray(), equipment = new JsonArray();
                for (IAttributeInstance attribute : living.getAttributeMap().getAllAttributes()) {
                    JsonObject value = new JsonObject();
                    value.addProperty("attribute", RegistryPropertyExtractor.attributeId(attribute.getAttribute().getName()));
                    value.addProperty("base_value", attribute.getBaseValue());
                    value.addProperty("default_value", attribute.getAttributeValue());
                    attributes.add(value);
                }
                json.add("default_attributes", attributes);
                for (EntityEquipmentSlot slot : EntityEquipmentSlot.values()) {
                    ItemStack worn = living.getItemStackFromSlot(slot);
                    if (worn.isEmpty()) continue;
                    JsonObject equipmentRow = context.stackJson(worn);
                    equipmentRow.addProperty("slot", slot.getName());
                    equipment.add(equipmentRow);
                }
                json.add("default_equipment", equipment);
                ResourceLocation table = ClassicAccess.call(living, "getLootTable", "func_184647_J", null, null);
                if (table != null) json.addProperty("default_loot_table", table.toString());
            }
            if (entity instanceof EntityAnimal) {
                JsonArray foods = new JsonArray();
                for (Item item : ForgeRegistries.ITEMS) {
                    if (((EntityAnimal) entity).isBreedingItem(new ItemStack(item))) foods.add(item.getRegistryName().toString());
                }
                json.add("breeding_items", foods);
            }
            json.addProperty("runtime_properties_available", true);
        } catch (Throwable failure) {
            json.addProperty("runtime_properties_available", false);
            context.report().error(ID, id, failure);
        }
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

    private static java.util.Set<KeyBinding> vanillaKeyMappings(Object options) {
        java.util.Set<KeyBinding> mappings = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (java.lang.reflect.Field field : options.getClass().getFields()) {
            if (!KeyBinding.class.isAssignableFrom(field.getType())) continue;
            try {
                Object value = field.get(options);
                if (value instanceof KeyBinding) mappings.add((KeyBinding) value);
            } catch (IllegalAccessException ignored) {
                // Non-public loader fields cannot establish vanilla ownership.
            }
        }
        return mappings;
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
