package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.task.ExportContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Collects JEI 20 drawables and crafting stations using the public API. */
public final class JeiRecipeGuiStage extends RecipeLayoutStage {
    private final IJeiRuntime runtime;

    public JeiRecipeGuiStage() {
        this(McModsJeiPlugin.runtime());
    }

    JeiRecipeGuiStage(IJeiRuntime runtime) {
        this.runtime = runtime;
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked", "removal"})
    protected List<Entry> discover(ExportContext context) {
        if (runtime == null) {
            context.report().addCount(ID, "runtime_unavailable", 1);
            return List.of();
        }
        List<IRecipeType<?>> types = runtime.getJeiHelpers().getAllRecipeTypes()
            .sorted(Comparator.comparing(type -> type.getUid().toString()))
            .toList();
        List<Entry> discovered = new ArrayList<>();
        int ordinal = 0;
        for (IRecipeType type : types) {
            IRecipeCategory category;
            List<?> recipes;
            try {
                category = runtime.getRecipeManager().getRecipeCategory(type);
                if (category == null || category.getWidth() < 1 || category.getHeight() < 1) {
                    throw new IllegalStateException("JEI category missing or invalid dimensions");
                }
                recipes = runtime.getRecipeManager().createRecipeLookup(type).includeHidden().get().toList();
            } catch (Throwable failure) {
                context.report().error(ID, type.getUid(), failure);
                continue;
            }
            Category metadata = new Category(type.getUid(), category::getTitle, category.getWidth(), category.getHeight(),
                () -> serializeRecipeCatalysts(context, type));
            int localIndex = 0;
            for (Object recipe : recipes) {
                ResourceLocation registeredId = registeredRecipeId(context, type, category, recipe);
                int recipeIndexInCategory = localIndex++;
                boolean canonicalRecipeId = registeredId != null;
                ResourceLocation recipeId = canonicalRecipeId
                    ? registeredId
                    : generatedRecipeId(type.getUid(), recipeIndexInCategory);
                String recipeIdSource = canonicalRecipeId
                    ? recipeIdSource(recipe, registeredId)
                    : "generated_index";
                Entry exportEntry = new Entry(
                    ordinal++,
                    metadata,
                    recipe,
                    recipeIndexInCategory,
                    recipeId,
                    recipeIdSource,
                    canonicalRecipeId,
                    underlyingRecipeTypeId(context, recipe, recipeId),
                    () -> createLayout(context, category, recipe)
                );
                discovered.add(exportEntry);
            }
        }

        return discovered;
    }

    private <R> Layout createLayout(ExportContext context, IRecipeCategory<R> category, R recipe) {
        var layout = runtime.getRecipeManager().createRecipeLayoutDrawable(
            category, recipe, runtime.getJeiHelpers().getFocusFactory().getEmptyFocusGroup()
        ).orElseThrow(() -> new IllegalStateException("JEI refused to create a recipe layout"));
        layout.setPosition(PADDING, PADDING);
        return new Layout() {
            public void draw(GuiGraphics graphics) { layout.drawRecipe(graphics, -1000, -1000); }
            public JsonArray slots() { return serializeSlots(context, layout); }
            public void clearIngredients() {
                layout.getRecipeSlotsView().getSlotViews().forEach(JeiRecipeGuiStage::suppressIngredient);
            }
            public void verifyEmpty() {
                layout.getRecipeSlotsView().getSlotViews().forEach(JeiRecipeGuiStage::requireEmptyDisplay);
            }
        };
    }

    static void suppressIngredient(IRecipeSlotView slot) {
        if (slot instanceof IRecipeSlotDrawable drawable) {
            // createDisplayOverrides reuses a previous override, including its ingredients.
            drawable.clearDisplayOverrides();
            drawable.createDisplayOverrides();
        }
        requireEmptyDisplay(slot);
    }

    private static void requireEmptyDisplay(IRecipeSlotView slot) {
        if (slot.getDisplayedIngredient().isPresent()) {
            throw new IllegalStateException("JEI slot still displays an ingredient");
        }
    }

    // Direct slots use layout-relative rectangles. Widget slots use parent-relative
    // rectangles and JEI reports their screen offset through the public hit test.
    static Map<IRecipeSlotView, ScreenPosition> slotOffsets(IRecipeLayoutDrawable<?> layout) {
        var offsets = new IdentityHashMap<IRecipeSlotView, ScreenPosition>();
        var slots = layout.getRecipeSlotsView().getSlotViews();
        ScreenPosition origin = new ScreenPosition(PADDING, PADDING);
        if (!(layout instanceof IRecipeExtrasBuilder extras)) {
            slots.forEach(slot -> offsets.put(slot, origin));
            return offsets;
        }
        extras.getRecipeSlots().getSlots().forEach(slot -> offsets.put(slot, origin));
        if (offsets.size() < slots.size()) {
            Rect2i area = layout.getRect();
            // Only widget layouts need probes. Unreachable (e.g. scrolled out)
            // slots keep their bindings without invented canvas coordinates.
            int probes = 0;
            for (int y = 0; y < area.getHeight() && offsets.size() < slots.size(); y += 4) {
                for (int x = 0; x < area.getWidth() && offsets.size() < slots.size(); x += 4) {
                    if (++probes > 8192) {
                        return offsets;
                    }
                    layout.getSlotUnderMouse(area.getX() + x, area.getY() + y)
                        .ifPresent(hit -> offsets.put(hit.slot(), hit.offset()));
                }
            }
        }
        return offsets;
    }

    static String wireRole(RecipeIngredientRole role) {
        return role == RecipeIngredientRole.CRAFTING_STATION ? "catalyst" : role.name().toLowerCase(Locale.ROOT);
    }

    @SuppressWarnings("removal")
    private JsonArray serializeSlots(ExportContext context, IRecipeLayoutDrawable<?> layout) {
        JsonArray slots = new JsonArray();
        var offsets = slotOffsets(layout);
        int slotIndex = 0;
        for (IRecipeSlotView slot : layout.getRecipeSlotsView().getSlotViews()) {
            JsonObject json = new JsonObject();
            json.addProperty("index", slotIndex++);
            String jeiRole = wireRole(slot.getRole());
            json.addProperty("role", jeiRole);
            json.addProperty("jei_role", jeiRole);
            slot.getSlotName().ifPresent(name -> json.addProperty("name", name));

            JsonArray alternatives = new JsonArray();
            slot.getAllIngredients().forEach(ingredient -> {
                try {
                    alternatives.add(serializeIngredient(context, ingredient));
                } catch (Throwable failure) {
                    context.report().error(ID, "slot_" + json.get("index") + ":ingredient", failure);
                }
            });
            json.addProperty("clickable", alternatives.size() > 0);
            json.add("alternatives", alternatives);

            try {
                List<ItemStack> itemStacks = slot.getItemStacks().toList();
                if (!itemStacks.isEmpty()) {
                    runtime.getIngredientManager().getIngredientHelper(VanillaTypes.ITEM_STACK)
                        .getTagKeyEquivalent(itemStacks)
                        .ifPresent(tag -> json.addProperty("item_tag_equivalent", tag.location().toString()));
                }
            } catch (Throwable failure) {
                context.report().error(ID, "slot_" + (slotIndex - 1) + ":tag", failure);
            }
            if (slot instanceof IRecipeSlotDrawable drawable) {
                JsonArray tooltip = new JsonArray();
                try {
                    for (Component component : drawable.getTooltip()) {
                        JsonObject line = new JsonObject();
                        line.addProperty("text", component.getString());
                        line.add("texts", context.componentNames(component));
                        if (component.getContents() instanceof TranslatableContents translatable) {
                            line.addProperty("translation_key", translatable.getKey());
                        }
                        tooltip.add(line);
                    }
                } catch (Throwable throwable) {
                    context.report().error(ID, "slot_" + (slotIndex - 1) + ":tooltip", throwable);
                }
                json.add("_jei_tooltip", tooltip);
                ScreenPosition offset = offsets.get(slot);
                if (offset != null) {
                    writeSlotGeometry(json, drawable, offset);
                }
            } else {
                json.addProperty("coordinates_available", false);
            }
            slots.add(json);
        }
        return slots;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private JsonObject serializeIngredient(ExportContext context, ITypedIngredient<?> typedIngredient) {
        return serializeTypedIngredient(context, (ITypedIngredient) typedIngredient);
    }

    JsonArray serializeRecipeCatalysts(ExportContext context, IRecipeType<?> type) {
        List<JsonObject> catalysts = new ArrayList<>();
        try {
            runtime.getRecipeManager()
                .createCraftingStationLookup(type)
                .includeHidden()
                .get()
                .forEach(ingredient -> {
                    try {
                        catalysts.add(serializeIngredient(context, ingredient));
                    } catch (Throwable throwable) {
                        context.report().error(
                            ID,
                            type.getUid() + ":catalyst",
                            throwable
                        );
                    }
                });
        } catch (Throwable throwable) {
            context.report().error(ID, type.getUid() + ":catalysts", throwable);
        }
        return JeiIngredientJson.stableUnique(catalysts);
    }

    private <T> JsonObject serializeTypedIngredient(ExportContext context, ITypedIngredient<T> typedIngredient) {
        JsonObject json = new JsonObject();
        T ingredient = typedIngredient.getIngredient();
        IIngredientHelper<T> helper = runtime.getIngredientManager().getIngredientHelper(typedIngredient.getType());
        json.addProperty("type", typedIngredient.getType().getUid());
        ResourceLocation resource = JeiIngredientBridge.resource(helper, ingredient);
        if (resource != null) {
            json.addProperty("resource_location", resource.toString());
        } else {
            json.addProperty("resource_location_unavailable", true);
        }
        String uniqueId = JeiIngredientBridge.uniqueId(helper, ingredient, resource);
        if (uniqueId == null) {
            json.addProperty("unique_id_unavailable", true);
        } else {
            json.addProperty("unique_id", uniqueId);
        }
        long amount = JeiIngredientBridge.amount(ingredient, () -> helper.getAmount(ingredient));
        if (amount >= 0) {
            json.addProperty("amount", amount);
        }

        typedIngredient.getItemStack().ifPresentOrElse(stack -> {
            JsonObject stackJson = context.stackJson(stack);
            stackJson.entrySet().forEach(entry -> json.add(entry.getKey(), entry.getValue()));
        }, () -> context.addComponents(json, "components", JeiIngredientBridge.fluidComponents(ingredient), resource));
        return json;
    }

    @SuppressWarnings("removal")
    static void writeSlotGeometry(JsonObject slot, IRecipeSlotDrawable drawable, ScreenPosition offset) {
        // JEI draws the ingredient at the slot origin. Its declared size includes
        // custom renderer dimensions. Offset decorations are already in the PNG.
        Rect2i source = drawable.getRect();
        JsonObject bounds = rect(offset.x() + source.getX(), offset.y() + source.getY(), source.getWidth(), source.getHeight());
        slot.add("rect", bounds);
        slot.add("visual_rect", bounds.deepCopy());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ResourceLocation registeredRecipeId(
        ExportContext context,
        IRecipeType type,
        IRecipeCategory category,
        Object recipe
    ) {
        try {
            ResourceLocation id = category.getRegistryName(recipe);
            if (id != null) {
                return id;
            }
        } catch (Throwable throwable) {
            context.report().error(ID, type.getUid() + ":recipe_id", throwable);
        }
        if (recipe instanceof RecipeHolder<?> holder) {
            return holder.id().location();
        }
        return null;
    }

    private static String recipeIdSource(Object recipe, ResourceLocation registeredId) {
        if (recipe instanceof RecipeHolder<?> holder && holder.id().location().equals(registeredId)) {
            return "minecraft_recipe";
        }
        return "jei_category";
    }

}
