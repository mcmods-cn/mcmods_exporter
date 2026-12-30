package cn.mcmod.wiki.exporter.stage;

import com.mojang.blaze3d.vertex.PoseStack;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.gui.builder.IIngredientAcceptor;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotTooltipCallback;
import mezz.jei.api.gui.ingredient.IRecipeSlotView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.material.Fluid;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** Shared builder and slot store. Ingredient-free drawing never mutates the bindings. */
@SuppressWarnings("removal")
final class JeiLayoutCapture implements IRecipeLayoutBuilder {
    private final IJeiRuntime runtime;
    private final JeiPlatform platform;
    private final Consumer<Throwable> report;
    private final List<Slot> slots = new ArrayList<>();
    private boolean shapeless;
    private boolean builderUsed;

    JeiLayoutCapture(IJeiRuntime runtime, JeiPlatform platform, Consumer<Throwable> report) {
        this.runtime = runtime;
        this.platform = platform;
        this.report = report;
    }

    // Inspect erased interface descriptors, including Java's generated generic bridges.
    // ClassValue also handles inherited overrides without pinning category classes.
    private record Hooks(boolean builder, boolean legacy, boolean slotsDraw) {}
    private static final ClassValue<Hooks> HOOKS = new ClassValue<>() {
        @Override protected Hooks computeValue(Class<?> type) {
            return new Hooks(
                overrides(type, "setRecipe", IRecipeLayoutBuilder.class, Object.class, IFocusGroup.class)
                    || overrides(type, "setRecipe", IRecipeLayoutBuilder.class, Object.class, List.class),
                overrides(type, "setRecipe", IRecipeLayout.class, Object.class, IIngredients.class),
                overrides(type, "draw", Object.class, IRecipeSlotsView.class, PoseStack.class, double.class, double.class)
            );
        }
        private boolean overrides(Class<?> type, String name, Class<?>... parameters) {
            try {
                return type.getMethod(name, parameters).getDeclaringClass() != IRecipeCategory.class;
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException(e);
            }
        }
    };

    static final IFocusGroup EMPTY_FOCUS = new IFocusGroup() {
        @Override public boolean isEmpty() { return true; }
        @Override public List<IFocus<?>> getAllFocuses() { return List.of(); }
        @Override public Stream<IFocus<?>> getFocuses(RecipeIngredientRole role) { return Stream.empty(); }
        @Override public <T> Stream<IFocus<T>> getFocuses(IIngredientType<T> type) { return Stream.empty(); }
        @Override public <T> Stream<IFocus<T>> getFocuses(IIngredientType<T> type, RecipeIngredientRole role) {
            return Stream.empty();
        }
    };

    <T> void capture(IRecipeCategory<T> category, T recipe, IFocusGroup focuses) {
        Hooks hooks = HOOKS.get(category.getClass());
        if (hooks.builder || !hooks.legacy) {
            try {
                // JEI's default group overload dispatches to the transitional List<IFocus<?>> API.
                category.setRecipe(this, recipe, focuses);
                if (builderUsed || !hooks.legacy) return;
            } catch (RuntimeException | LinkageError failure) {
                if (!hooks.legacy) throw failure;
                report.accept(failure);
            }
            // Some mixed categories only populate the builder for a subset of recipes.
            slots.clear();
            shapeless = false;
        }
        IIngredients values = new JeiLegacyIngredients();
        category.setIngredients(recipe, values);
        category.setRecipe(platform.legacy(this, focuses), recipe, values);
    }

    <T> IIngredientHelper<T> helper(IIngredientType<T> type) {
        return runtime.getIngredientManager().getIngredientHelper(type);
    }

    List<Slot> slots() {
        return List.copyOf(slots);
    }

    @Override
    public IRecipeSlotBuilder addSlot(RecipeIngredientRole role, int x, int y) {
        builderUsed = true;
        Slot slot = new Slot(role, x, y);
        slots.add(slot);
        return slot;
    }

    @Override
    public IIngredientAcceptor<?> addInvisibleIngredients(RecipeIngredientRole role) {
        builderUsed = true;
        // Lookup-only ingredients have no GUI bindings, as in JEI's InvisibleRecipeLayoutSlotSource.
        return new Slot(role, 0, 0);
    }

    @Override
    public void moveRecipeTransferButton(int x, int y) {
        // Transfer controls belong to the surrounding screen.
    }

    @Override
    public void createFocusLink(IIngredientAcceptor<?>... linked) {
        // An empty focus group leaves all linked alternatives in declaration order.
    }

    @Override
    public void createFocusLink(IRecipeSlotBuilder... linked) {
        // Older builder signature, also unfiltered.
    }

    @Override
    public void setShapeless() {
        shapeless = true;
    }

    @Override
    public void setShapeless(int x, int y) {
        setShapeless();
    }

    boolean shapeless() {
        return shapeless;
    }

    IRecipeSlotsView emptyView() {
        return new EmptyView(slots.stream().<IRecipeSlotView>map(slot ->
            new View(slot.role, slot.name, List.of())).toList());
    }

    <T> void draw(IRecipeCategory<T> category, T recipe, IDrawable background, PoseStack pose, int padding) {
        pose.pushPose();
        try {
            pose.translate(padding, padding, 0);
            // Never synthesize a frame for a bare slot. Many categories bake frames into the base.
            Map<IDrawable, Set<Position>> drawn = new IdentityHashMap<>();
            new Decoration(background, 0, 0).draw(pose, drawn, 0);
            for (Slot slot : slots) {
                if (slot.background != null) slot.background.draw(pose, drawn, 0);
            }
            pose.pushPose();
            try {
                if (HOOKS.get(category.getClass()).slotsDraw) {
                    category.draw(recipe, emptyView(), pose, -10000.0, -10000.0);
                } else {
                    category.draw(recipe, pose, -10000.0, -10000.0);
                }
            } finally {
                pose.popPose();
            }
            for (Slot slot : slots) {
                if (slot.overlay != null) slot.overlay.draw(pose, drawn, 200);
            }
        } finally {
            pose.popPose();
        }
    }

    private record Position(int x, int y) {}

    record Decoration(IDrawable drawable, int x, int y) {
        void draw(PoseStack pose, Map<IDrawable, Set<Position>> drawn, int z) {
            if (!drawn.computeIfAbsent(drawable, ignored -> new HashSet<>()).add(new Position(x, y))) return;
            pose.pushPose();
            try {
                pose.translate(0, 0, z);
                drawable.draw(pose, x, y);
            } finally {
                pose.popPose();
            }
        }
    }

    Slot legacySlot(RecipeIngredientRole role, int x, int y, int width, int height, int insetX, int insetY) {
        Slot slot = new Slot(role, x, y);
        slot.width = width;
        slot.height = height;
        slot.insetX = insetX;
        slot.insetY = insetY;
        slots.add(slot);
        return slot;
    }

    final class Slot implements IRecipeSlotBuilder {
        private final RecipeIngredientRole role;
        private final int x, y;
        private int width = 16, height = 16;
        private int insetX, insetY;
        private String name;
        private Decoration background, overlay;
        private final List<ITypedIngredient<?>> alternatives = new ArrayList<>();
        private final List<IRecipeSlotTooltipCallback> callbacks = new ArrayList<>();
        private final Map<IIngredientType<?>, IIngredientRenderer<?>> renderers = new IdentityHashMap<>();

        private Slot(RecipeIngredientRole role, int x, int y) {
            this.role = role;
            this.x = x;
            this.y = y;
        }

        Rect2i rect() {
            // JEI's ingredient origin and renderer size exclude the independent decoration bounds.
            return new Rect2i(x, y, width, height);
        }

        Rect2i visualRect() {
            return new Rect2i(x + insetX, y + insetY, width - 2 * insetX, height - 2 * insetY);
        }

        <T> void legacyRenderer(IIngredientType<T> type, IIngredientRenderer<T> renderer) {
            renderers.put(type, renderer);
        }

        <T> void replace(IIngredientType<T> type, List<T> values) {
            alternatives.clear();
            if (values != null) addIngredients(type, values);
        }

        IRecipeSlotView view() {
            return new View(role, name, List.copyOf(alternatives));
        }

        @Override
        public IRecipeSlotBuilder setSlotName(String name) {
            this.name = name;
            return this;
        }

        @Override
        public IRecipeSlotBuilder setBackground(IDrawable drawable, int dx, int dy) {
            background = new Decoration(drawable, x + dx, y + dy);
            return this;
        }

        @Override
        public IRecipeSlotBuilder setOverlay(IDrawable drawable, int dx, int dy) {
            overlay = new Decoration(drawable, x + dx, y + dy);
            return this;
        }

        @Override
        public IRecipeSlotBuilder setFluidRenderer(int capacity, boolean showCapacity, int width, int height) {
            return setFluidRenderer((long) capacity, showCapacity, width, height);
        }

        @Override
        public IRecipeSlotBuilder setFluidRenderer(long capacity, boolean showCapacity, int width, int height) {
            this.width = width;
            this.height = height;
            return this;
        }

        @Override
        public <T> IRecipeSlotBuilder setCustomRenderer(IIngredientType<T> type, IIngredientRenderer<T> renderer) {
            width = renderer.getWidth();
            height = renderer.getHeight();
            renderers.put(type, renderer);
            return this;
        }

        @Override
        public IRecipeSlotBuilder addTooltipCallback(IRecipeSlotTooltipCallback callback) {
            callbacks.add(callback);
            return this;
        }

        @Override
        public <T> IRecipeSlotBuilder addIngredients(IIngredientType<T> type, List<T> values) {
            for (T value : values) addIngredient(type, value);
            return this;
        }

        @Override
        public <T> IRecipeSlotBuilder addIngredient(IIngredientType<T> type, T value) {
            if (value != null && !(value instanceof ItemStack stack && stack.isEmpty())) {
                try {
                    alternatives.add(runtime.createTypedIngredient(type, value));
                } catch (Throwable failure) {
                    report.accept(failure);
                }
            }
            return this;
        }

        @Override
        public IRecipeSlotBuilder addIngredientsUnsafe(List<?> values) {
            for (Object value : values) {
                if (value == null) continue;
                try {
                    addIngredient(runtime.getIngredientManager().getIngredientType(value), value);
                } catch (Throwable failure) {
                    report.accept(failure);
                }
            }
            return this;
        }

        @Override
        public IRecipeSlotBuilder addFluidStack(Fluid fluid, long amount) {
            return addFluidStack(fluid, amount, null);
        }

        @Override
        public IRecipeSlotBuilder addFluidStack(Fluid fluid, long amount, CompoundTag tag) {
            try {
                platform.addFluid(runtime, this, fluid, amount, tag);
            } catch (Throwable failure) {
                report.accept(failure);
            }
            return this;
        }

        List<Component> tooltip(IRecipeSlotView view) {
            List<Component> lines = new ArrayList<>();
            try {
                view.getDisplayedIngredient().ifPresent(value -> appendTooltip(value, lines));
            } catch (Throwable failure) {
                report.accept(failure);
            }
            for (IRecipeSlotTooltipCallback callback : callbacks) {
                try {
                    callback.onTooltip(view, lines);
                } catch (Throwable failure) {
                    report.accept(failure);
                }
            }
            return lines;
        }

        @SuppressWarnings("unchecked")
        private <T> void appendTooltip(ITypedIngredient<T> value, List<Component> lines) {
            IIngredientRenderer<T> renderer = (IIngredientRenderer<T>) renderers.get(value.getType());
            if (renderer == null) renderer = runtime.getIngredientManager().getIngredientRenderer(value.getType());
            lines.addAll(renderer.getTooltip(value.getIngredient(), TooltipFlag.Default.NORMAL));
        }
    }

    private record View(RecipeIngredientRole role, String name, List<ITypedIngredient<?>> values)
        implements IRecipeSlotView {
        @Override public RecipeIngredientRole getRole() { return role; }
        @Override public Optional<String> getSlotName() { return Optional.ofNullable(name); }
        @Override public boolean isEmpty() { return values.isEmpty(); }
        @Override public Stream<ITypedIngredient<?>> getAllIngredients() { return values.stream(); }
        @Override public Optional<ITypedIngredient<?>> getDisplayedIngredient() { return values.stream().findFirst(); }
        @Override public <T> Stream<T> getIngredients(IIngredientType<T> type) {
            return values.stream().flatMap(value -> value.getIngredient(type).stream());
        }
        @Override public <T> Optional<T> getDisplayedIngredient(IIngredientType<T> type) {
            return getDisplayedIngredient().flatMap(value -> value.getIngredient(type));
        }
        @Override public void drawHighlight(PoseStack pose, int color) {
            // No hovered slots during capture.
        }
    }

    private record EmptyView(List<IRecipeSlotView> slots) implements IRecipeSlotsView {
        @Override public List<IRecipeSlotView> getSlotViews() { return slots; }
        @Override public List<IRecipeSlotView> getSlotViews(RecipeIngredientRole role) {
            return slots.stream().filter(slot -> slot.getRole() == role).toList();
        }
        @Override public Optional<IRecipeSlotView> findSlotByName(String name) {
            return slots.stream().filter(slot -> slot.getSlotName().filter(name::equals).isPresent()).findFirst();
        }
    }
}
