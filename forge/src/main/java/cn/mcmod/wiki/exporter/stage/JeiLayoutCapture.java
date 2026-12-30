package cn.mcmod.wiki.exporter.stage;

import com.mojang.blaze3d.vertex.PoseStack;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IGuiFluidStackGroup;
import mezz.jei.api.gui.ingredient.IGuiIngredient;
import mezz.jei.api.gui.ingredient.IGuiIngredientGroup;
import mezz.jei.api.gui.ingredient.IGuiItemStackGroup;
import mezz.jei.api.gui.ingredient.ITooltipCallback;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** One focus-free JEI 7 layout per presentation. No JEI GUI or ingredient renderer draws the slots. */
final class JeiLayoutCapture implements IRecipeLayout {
    private final IIngredientManager manager;
    private final Consumer<Throwable> report;
    private final Map<IIngredientType<?>, Group<?>> groups = new IdentityHashMap<>();
    private final Items items = new Items();
    private final Tanks tanks = new Tanks();
    private final List<Slot<?>> slots = new ArrayList<>();
    private final JeiLegacyIngredients declared = new JeiLegacyIngredients();
    private IRecipeCategory<?> category;
    private boolean shapeless;
    private int transferX;
    private int transferY;

    JeiLayoutCapture(IIngredientManager manager, Consumer<Throwable> report) {
        this.manager = manager;
        this.report = report;
    }

    <T> void capture(IRecipeCategory<T> category, T recipe) {
        this.category = category;
        category.setIngredients(recipe, declared);
        category.setRecipe(this, recipe, declared);
    }

    List<Slot<?>> slots() { return Collections.unmodifiableList(slots); }
    boolean shapeless() { return shapeless; }
    @Override public IRecipeCategory<?> getRecipeCategory() { return category; }
    @Override public IGuiItemStackGroup getItemStacks() { return items; }
    @Override public IGuiFluidStackGroup getFluidStacks() { return tanks; }
    @Override public void setShapeless() { shapeless = true; }
    @Override public void moveRecipeTransferButton(int x, int y) { transferX = x; transferY = y; }
    @Override public IFocus<?> getFocus() { return null; }
    @Override public <T> IFocus<T> getFocus(IIngredientType<T> type) { return null; }

    @SuppressWarnings("unchecked")
    @Override public <T> Group<T> getIngredientsGroup(IIngredientType<T> type) {
        Group<?> group = groups.get(type);
        return group == null ? new Group<>(type) : (Group<T>) group;
    }

    <T> void draw(IRecipeCategory<T> category, T recipe, IDrawable background, PoseStack pose) {
        drawAt(pose, background, 0, 0, 0);
        for (Slot<?> slot : slots) drawAt(pose, slot.background, slot.x, slot.y, 0);
        pose.pushPose();
        try {
            category.draw(recipe, pose, -10000.0, -10000.0);
        } finally {
            pose.popPose();
        }
        for (Slot<?> slot : slots) drawAt(pose, slot.overlay, slot.x, slot.y, 200);
    }

    private static void drawAt(PoseStack pose, IDrawable layer, int x, int y, int depth) {
        if (layer == null) return;
        pose.pushPose();
        try {
            if (depth != 0) pose.translate(0, 0, depth);
            layer.draw(pose, x, y);
        } finally {
            pose.popPose();
        }
    }

    private final class Items extends Group<ItemStack> implements IGuiItemStackGroup {
        Items() { super(VanillaTypes.ITEM); }

        @Override public void init(int index, boolean input, int x, int y) {
            init(index, input, null, x, y, 18, 18, 1, 1);
        }

        @Override public void set(int index, ItemStack value) { super.set(index, value); }
    }

    private final class Tanks extends Group<FluidStack> implements IGuiFluidStackGroup {
        Tanks() { super(VanillaTypes.FLUID); }

        @Override public void init(int index, boolean input, int x, int y, int width, int height,
                                   int capacityMb, boolean showCapacity, IDrawable overlay) {
            init(index, input, null, x, y, width, height, 0, 0);
            Slot<FluidStack> slot = entries.get(index);
            slot.capacityMb = capacityMb;
            slot.showCapacity = showCapacity;
            setOverlay(index, overlay);
        }

        @Override public void set(int index, FluidStack value) { super.set(index, value); }
    }

    class Group<T> implements IGuiIngredientGroup<T> {
        final IIngredientType<T> type;
        final Map<Integer, Slot<T>> entries = new TreeMap<>();
        final List<ITooltipCallback<T>> callbacks = new ArrayList<>();
        IFocus<T> focus;

        Group(IIngredientType<T> type) {
            this.type = type;
            groups.put(type, this);
        }

        @Override public void init(int index, boolean input, int x, int y) {
            init(index, input, null, x, y, 16, 16, 0, 0);
        }

        @Override public void init(int index, boolean input, IIngredientRenderer<T> renderer,
                                   int x, int y, int width, int height, int padX, int padY) {
            Slot<T> slot = new Slot<>(this, index, input, renderer, x, y, width, height, padX, padY);
            Slot<T> replaced = entries.put(index, slot);
            if (replaced != null) slots.remove(replaced);
            slots.add(slot);
        }

        @Override public void set(IIngredients ingredients) {
            // JEI consumes two independent iterators in ascending group-local slot order.
            Iterator<List<T>> inputs = ingredients.getInputs(type).iterator();
            Iterator<List<T>> outputs = ingredients.getOutputs(type).iterator();
            for (Slot<T> slot : entries.values()) {
                Iterator<List<T>> source = slot.input ? inputs : outputs;
                if (source.hasNext()) set(slot.index, source.next());
            }
        }

        @Override public void set(int index, T value) { set(index, Collections.singletonList(value)); }

        @Override public void set(int index, List<T> alternatives) {
            Slot<T> slot = entries.get(index);
            if (slot == null) return;
            List<T> values = new ArrayList<>();
            if (alternatives != null) {
                for (T value : alternatives) {
                    if (value == null || (value instanceof ItemStack && ((ItemStack) value).isEmpty())) continue;
                    values.add(value);
                }
            }
            slot.values = Collections.unmodifiableList(values);
        }

        @Override public void setBackground(int index, IDrawable drawable) {
            Slot<T> slot = entries.get(index);
            if (slot != null) slot.background = drawable;
        }

        // 7.x passes the overlay through the tank init overload, not IGuiIngredientGroup.
        public void setOverlay(int index, IDrawable drawable) {
            Slot<T> slot = entries.get(index);
            if (slot != null) slot.overlay = drawable;
        }

        @Override public void addTooltipCallback(ITooltipCallback<T> callback) { callbacks.add(callback); }
        @Override public void setOverrideDisplayFocus(IFocus<T> focus) { this.focus = focus; }
        @Override public Map<Integer, Slot<T>> getGuiIngredients() { return Collections.unmodifiableMap(entries); }
    }

    final class Slot<T> implements IGuiIngredient<T> {
        private final Group<T> group;
        final int index, x, y, width, height, padX, padY;
        final boolean input;
        final IIngredientRenderer<T> renderer;
        IDrawable background, overlay;
        Integer capacityMb;
        boolean showCapacity;
        private List<T> values = Collections.emptyList();

        Slot(Group<T> group, int index, boolean input, IIngredientRenderer<T> renderer,
             int x, int y, int width, int height, int padX, int padY) {
            this.group = group;
            this.index = index;
            this.input = input;
            this.renderer = renderer;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.padX = padX;
            this.padY = padY;
        }

        IIngredientType<T> type() { return group.type; }
        Rect2i rect() { return new Rect2i(x, y, width, height); }
        Rect2i visualRect() {
            return new Rect2i(x + padX, y + padY, Math.max(0, width - 2 * padX), Math.max(0, height - 2 * padY));
        }

        @Override public boolean isInput() { return input; }
        @Override public List<T> getAllIngredients() { return values; }
        @Override public T getDisplayedIngredient() {
            if (values.isEmpty()) return null;
            IFocus<T> focus = group.focus;
            if (focus != null && (focus.getMode() == IFocus.Mode.INPUT) == input) {
                T matched = manager.getIngredientHelper(type()).getMatch(values, focus.getValue());
                if (matched != null) return matched;
            }
            return values.get(0);
        }

        List<Component> tooltip() {
            List<Component> lines = new ArrayList<>();
            T displayed = getDisplayedIngredient();
            if (displayed == null) return lines;
            try {
                IIngredientRenderer<T> source = renderer != null ? renderer : manager.getIngredientRenderer(type());
                if (source != null) lines.addAll(source.getTooltip(displayed, TooltipFlag.Default.NORMAL));
            } catch (Throwable failure) {
                report.accept(failure);
            }
            for (ITooltipCallback<T> callback : group.callbacks) {
                try {
                    callback.onTooltip(index, input, displayed, lines);
                } catch (Throwable failure) {
                    report.accept(failure);
                }
            }
            return lines;
        }

        @Override public void drawHighlight(PoseStack pose, int color, int dx, int dy) {
            // The export has no hovered slot.
        }
    }
}
