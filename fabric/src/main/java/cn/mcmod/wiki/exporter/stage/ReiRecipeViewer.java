package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.RecipeViewer;
import cn.mcmod.wiki.exporter.task.StageResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.architectury.fluid.FluidStack;
import me.shedaniel.math.Rectangle;
import me.shedaniel.rei.api.client.gui.widgets.Slot;
import me.shedaniel.rei.api.client.gui.widgets.Widget;
import me.shedaniel.rei.api.client.gui.widgets.Widgets;
import me.shedaniel.rei.api.client.registry.category.CategoryRegistry;
import me.shedaniel.rei.api.client.registry.display.DisplayRegistry;
import me.shedaniel.rei.api.client.registry.entry.EntryRegistry;
import me.shedaniel.rei.api.common.display.Display;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.plugin.common.displays.crafting.CraftingDisplay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/** Fabric 1.21.4 has no JEI distribution. Only link REI after loader detection. */
public final class ReiRecipeViewer extends RecipeViewer {
    @Override
    public boolean ready() {
        return !EntryRegistry.getInstance().isReloading();
    }

    @Override
    public String source() { return "rei_displays"; }

    @Override
    public List<ExportStage> stages(boolean images) {
        return images ? List.of(new Ingredients(true), new Layouts()) : List.of(new Ingredients(false));
    }

    @Override
    public List<RecipeHolder<?>> clientRecipes(ExportContext context) {
        var registry = DisplayRegistry.getInstance();
        var recipes = new TreeMap<String, RecipeHolder<?>>();
        for (var displays : registry.getAll().values()) {
            for (Display display : displays) {
                if (registry.getDisplayOrigin(display) instanceof RecipeHolder<?> holder) {
                    recipes.putIfAbsent(holder.id().location().toString(), holder);
                }
            }
        }
        return List.copyOf(recipes.values());
    }

    static JsonObject serialize(ExportContext context, EntryStack<?> entry) {
        Object value = entry.getValue();
        JsonObject json = new JsonObject();
        ResourceLocation id = entry.getIdentifier();
        if (value instanceof ItemStack stack) {
            id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            json = context.stackJson(stack);
            json.addProperty("amount", stack.getCount());
            json.addProperty("type", "item_stack");
        } else if (value instanceof FluidStack fluid) {
            id = BuiltInRegistries.FLUID.getKey(fluid.getFluid());
            json.addProperty("type", "fluid_stack");
            json.addProperty("amount", fluid.getAmount());
            context.addComponents(json, "components", fluid.getPatch(), id);
        } else {
            json.addProperty("type", entry.getType().getId().toString());
        }
        if (id == null) {
            json.addProperty("resource_location_unavailable", true);
            json.addProperty("unique_id_unavailable", true);
        } else {
            json.addProperty("resource_location", id.toString());
            String suffix = json.has("components") ? "|" + json.get("components").getAsString() : "";
            json.addProperty("unique_id", id + suffix);
        }
        return json;
    }

    static JsonObject serializeSlot(ExportContext context, int index, byte mark, Rectangle area, List<EntryStack<?>> entries) {
        JsonObject row = new JsonObject();
        row.addProperty("index", index);
        String role = switch (mark) {
            case Slot.INPUT -> "input";
            case Slot.OUTPUT -> "output";
            default -> "render_only";
        };
        row.addProperty("role", role);
        row.addProperty("jei_role", role);
        if (area.width > 0 && area.height > 0) {
            row.add("rect", RecipeLayoutStage.rect(area.x, area.y, area.width, area.height));
            row.add("visual_rect", row.get("rect").deepCopy());
        }
        JsonArray alternatives = new JsonArray();
        for (var entry : entries) {
            if (!entry.isEmpty()) alternatives.add(serialize(context, entry));
        }
        row.add("alternatives", alternatives);
        return row;
    }

    private static final class Ingredients implements ExportStage {
        private final IngredientCatalog catalog = new IngredientCatalog();
        private final boolean images;
        private List<EntryStack<?>> entries;
        private int index;

        Ingredients(boolean images) { this.images = images; }

        @Override
        public String id() { return IngredientCatalog.ID; }

        @Override
        public void start(ExportContext context) {
            entries = EntryRegistry.getInstance().getEntryStacks()
                .filter(entry -> !entry.isEmpty() && !(entry.getValue() instanceof ItemStack))
                .sorted(Comparator.comparing(entry -> String.valueOf(entry.getIdentifier()))).toList();
        }

        @Override
        public StageResult step(ExportContext context) throws Exception {
            if (index == entries.size()) {
                catalog.writeIndex(context);
                return StageResult.DONE;
            }
            EntryStack<?> entry = entries.get(index++);
            try {
                JsonObject row = serialize(context, entry);
                if (!row.has("resource_location")) return StageResult.MORE_WORK;
                ResourceLocation resource = ResourceLocation.parse(row.get("resource_location").getAsString());
                if (!context.matches(resource)) return StageResult.MORE_WORK;
                String uid = row.remove("type").getAsString();
                String kind = entry.getValue() instanceof FluidStack ? "fluid" : "custom";
                row.addProperty("ingredient_kind", kind);
                row.add("names", context.componentNames(entry.asFormattedText()));
                JsonArray tags = new JsonArray();
                entry.getTagsFor().map(tag -> tag.location().toString()).distinct().sorted().forEach(tags::add);
                row.add("tags", tags);
                JsonObject icons = new JsonObject();
                row.add("icons", icons);
                catalog.add(uid, kind, null, row);
                context.report().addCount(id(), "ingredients", 1);
                if (images) {
                    for (int size : context.config().imageSizes()) {
                        var path = IngredientCatalog.ingredientIconPath(context, IngredientCatalog.safeSlug(uid),
                            resource, row.get("unique_id").getAsString(), size);
                        OffscreenRenderer.renderGui(size, size, 16, 16, path,
                            graphics -> entry.render(graphics, new Rectangle(0, 0, 16, 16), -1000, -1000, 0));
                        icons.addProperty(Integer.toString(size), IngredientCatalog.relative(context, path));
                        context.report().addCount(id(), "images", 1);
                    }
                }
            } catch (Throwable failure) {
                context.report().error(id(), "rei_entry", failure);
            }
            return StageResult.MORE_WORK;
        }
    }

    private static final class Layouts extends RecipeLayoutStage {
        @Override
        protected List<Entry> discover(ExportContext context) {
            List<Entry> entries = new ArrayList<>();
            CategoryRegistry.getInstance().stream().sorted(Comparator.comparing(c -> c.getIdentifier().toString()))
                .forEach(category -> {
                    try {
                        collect(context, entries, category);
                    } catch (Throwable failure) {
                        context.report().error(ID, category.getIdentifier(), failure);
                    }
                });
            return entries;
        }

        private <D extends Display> void collect(ExportContext context, List<Entry> entries,
                                                 CategoryRegistry.CategoryConfiguration<D> config) {
            var category = config.getCategory();
            var registry = DisplayRegistry.getInstance();
            List<? extends D> displays = registry.get(category.getCategoryIdentifier());
            if (displays.isEmpty()) return;
            int width = displays.stream().mapToInt(category::getDisplayWidth).max().orElseThrow();
            int height = category.getDisplayHeight();
            if (width < 1 || height < 1) throw new IllegalArgumentException("Invalid display dimensions");
            ResourceLocation type = categoryId(config.getIdentifier());
            Category metadata = new Category(type, category::getTitle, width, height, () -> {
                List<JsonObject> stations = new ArrayList<>();
                config.getWorkstations().forEach(group -> group.forEach(stack -> {
                    if (!stack.isEmpty()) stations.add(serialize(context, stack));
                }));
                return JeiIngredientJson.stableUnique(stations);
            });
            int index = 0;
            for (D display : displays) {
                int local = index++;
                try {
                    Object origin = registry.getDisplayOrigin(display);
                    ResourceLocation id = origin instanceof RecipeHolder<?> holder
                        ? holder.id().location() : display.getDisplayLocation().orElse(null);
                    boolean canonical = id != null;
                    if (!canonical) id = generatedRecipeId(type, local);
                    String source = !canonical ? "generated_index" : origin instanceof RecipeHolder<?>
                        || context.recipeLayouts().containsKey(id) ? "minecraft_recipe" : "jei_category";
                    Object recipe = origin instanceof RecipeHolder<?> ? origin : display;
                    entries.add(new Entry(entries.size(), metadata, recipe, local, id, source, canonical,
                        underlyingRecipeTypeId(context, origin, id), () -> new WidgetsLayout(context,
                            config.getView(display).setupDisplay(display, new Rectangle(PADDING, PADDING, width, height)))));
                } catch (Throwable failure) {
                    context.report().error(ID, type, failure);
                }
            }
        }

        @Override
        protected void writeLayout(ExportContext context, JsonObject json, Entry entry) {
            if (entry.recipe() instanceof CraftingDisplay display && !context.recipeLayouts().containsKey(entry.recipeId())) {
                boolean shaped = !display.isShapeless();
                RecipeLayoutNormalizer.write(json, new RecipeLayoutNormalizer.NormalizedLayout(
                    shaped ? "shaped" : "shapeless", shaped, "recipe_class"));
            } else {
                super.writeLayout(context, json, entry);
            }
        }

        private static ResourceLocation categoryId(ResourceLocation id) {
            if (!id.getNamespace().equals("minecraft")) return id;
            return switch (id.getPath()) {
                case "plugins/crafting", "plugins/smelting", "plugins/smoking", "plugins/blasting",
                     "plugins/smithing", "plugins/anvil", "plugins/brewing", "plugins/composting", "plugins/fuel" ->
                    id.withPath(id.getPath().substring("plugins/".length()));
                case "plugins/stone_cutting" -> id.withPath("stonecutting");
                case "plugins/campfire" -> id.withPath("campfire_cooking");
                default -> id;
            };
        }

        private record WidgetsLayout(ExportContext context, List<Widget> widgets) implements Layout {
            @Override
            public void draw(GuiGraphics graphics) {
                widgets.forEach(widget -> widget.render(graphics, -1000, -1000, 0));
            }

            private Iterable<Slot> allSlots() {
                return Widgets.walk(widgets, listener -> listener instanceof Slot);
            }

            @Override
            public JsonArray slots() {
                JsonArray slots = new JsonArray();
                for (Slot slot : allSlots()) {
                    slots.add(serializeSlot(context, slots.size(), slot.getNoticeMark(), slot.getInnerBounds(), slot.getEntries()));
                }
                return slots;
            }

            @Override
            public void clearIngredients() {
                for (Slot slot : allSlots()) slot.clearEntries();
                verifyEmpty();
            }

            @Override
            public void verifyEmpty() {
                for (Slot slot : allSlots()) {
                    if (!slot.getEntries().isEmpty() || !slot.getCurrentEntry().isEmpty()) {
                        throw new IllegalStateException("REI widget still displays an ingredient");
                    }
                }
            }
        }
    }
}
