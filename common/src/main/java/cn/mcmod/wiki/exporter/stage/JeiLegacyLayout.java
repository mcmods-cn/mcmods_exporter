package cn.mcmod.wiki.exporter.stage;

import com.mojang.blaze3d.vertex.PoseStack;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IGuiIngredient;
import mezz.jei.api.gui.ingredient.IGuiIngredientGroup;
import mezz.jei.api.gui.ingredient.IGuiItemStackGroup;
import mezz.jei.api.gui.ingredient.ITooltipCallback;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.subtypes.UidContext;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Legacy JEI addresses slots by a group-local integer, independently of declaration order. */
@SuppressWarnings("removal")
class JeiLegacyLayout implements IRecipeLayout {
    private final IFocusGroup focuses;
    private final JeiLayoutCapture capture;
    private final Map<IIngredientType<?>, Group<?>> groups = new IdentityHashMap<>();
    private final Items items;

    JeiLegacyLayout(JeiLayoutCapture capture, IFocusGroup focuses) {
        this.capture = capture;
        this.focuses = focuses;
        this.items = new Items();
    }

    @Override public IGuiItemStackGroup getItemStacks() { return items; }
    @Override public void setShapeless() { capture.setShapeless(); }
    @Override public void moveRecipeTransferButton(int x, int y) { capture.moveRecipeTransferButton(x, y); }

    @Override public <T> IFocus<T> getFocus(IIngredientType<T> type) {
        return focuses.getFocuses(type).findFirst().orElse(null);
    }

    @SuppressWarnings("unchecked")
    @Override public <T> IGuiIngredientGroup<T> getIngredientsGroup(IIngredientType<T> type) {
        Group<?> group = groups.get(type);
        return group == null ? new Group<>(type) : (Group<T>) group;
    }

    private final class Items extends Group<ItemStack> implements IGuiItemStackGroup {
        Items() { super(VanillaTypes.ITEM_STACK); }

        @Override public void init(int index, boolean input, int x, int y) {
            init(index, input, null, x, y, 18, 18, 1, 1);
        }

        @Override public void set(int index, ItemStack value) { super.set(index, value); }
    }

    class Group<T> implements IGuiIngredientGroup<T> {
        private final IIngredientType<T> type;
        private final Map<Integer, Entry> entries = new TreeMap<>();
        private final List<ITooltipCallback<T>> callbacks = new ArrayList<>();
        private IFocus<T> focus;

        Group(IIngredientType<T> type) {
            this.type = type;
            this.focus = getFocus(type);
            groups.put(type, this);
        }

        @Override public void init(int index, boolean input, int x, int y) {
            init(index, input, null, x, y, 16, 16, 0, 0);
        }

        @Override
        public void init(int index, boolean input, IIngredientRenderer<T> renderer,
                         int x, int y, int width, int height, int insetX, int insetY) {
            var role = input ? RecipeIngredientRole.INPUT : RecipeIngredientRole.OUTPUT;
            var slot = capture.legacySlot(role, x, y, width, height, insetX, insetY);
            if (renderer != null) slot.legacyRenderer(type, renderer);
            Entry entry = new Entry(index, input, slot);
            entries.put(index, entry);
            callbacks.forEach(entry::addCallback);
        }

        void initTank(int index, boolean input, int x, int y, int width, int height, IDrawable overlay) {
            init(index, input, null, x, y, width, height, 0, 0);
            if (overlay != null) entries.get(index).slot.setOverlay(overlay, 0, 0);
        }

        @Override public void set(IIngredients values) {
            var inputs = values.getInputs(type).iterator();
            var outputs = values.getOutputs(type).iterator();
            for (Entry entry : entries.values()) {
                var source = entry.input ? inputs : outputs;
                if (source.hasNext()) set(entry.index, source.next());
            }
        }

        @Override public void set(int index, T value) { set(index, Collections.singletonList(value)); }

        @Override public void set(int index, List<T> alternatives) {
            Entry entry = entries.get(index);
            if (entry != null) entry.slot.replace(type, alternatives);
        }

        @Override public void setBackground(int index, IDrawable drawable) {
            Entry entry = entries.get(index);
            if (entry != null) entry.slot.setBackground(drawable, 0, 0);
        }

        @Override public void addTooltipCallback(ITooltipCallback<T> callback) {
            callbacks.add(callback);
            entries.values().forEach(entry -> entry.addCallback(callback));
        }

        @Override public Map<Integer, ? extends IGuiIngredient<T>> getGuiIngredients() {
            return Collections.unmodifiableMap(entries);
        }

        @Override public void setOverrideDisplayFocus(IFocus<T> focus) { this.focus = focus; }

        private final class Entry implements IGuiIngredient<T> {
            private final int index;
            private final boolean input;
            private final JeiLayoutCapture.Slot slot;

            Entry(int index, boolean input, JeiLayoutCapture.Slot slot) {
                this.index = index;
                this.input = input;
                this.slot = slot;
            }

            void addCallback(ITooltipCallback<T> callback) {
                slot.addTooltipCallback((view, lines) -> {
                    T value = getDisplayedIngredient();
                    if (value != null) callback.onTooltip(index, input, value, lines);
                });
            }

            @Override public IIngredientType<T> getIngredientType() { return type; }
            @Override public boolean isInput() { return input; }
            @Override public List<T> getAllIngredients() { return slot.view().getIngredients(type).toList(); }
            @Override public T getDisplayedIngredient() {
                var view = slot.view();
                if (focus != null && focus.getRole() == view.getRole()) {
                    var helper = capture.helper(type);
                    String wanted = helper.getUniqueId(focus.getTypedValue().getIngredient(),
                        UidContext.Ingredient);
                    for (T value : getAllIngredients()) {
                        if (wanted.equals(helper.getUniqueId(value, UidContext.Ingredient))) {
                            return value;
                        }
                    }
                }
                return view.getDisplayedIngredient(type).orElse(null);
            }
            @Override public void drawHighlight(PoseStack pose, int color, int dx, int dy) {
                // No mouse hover during offscreen capture.
            }
        }
    }
}
