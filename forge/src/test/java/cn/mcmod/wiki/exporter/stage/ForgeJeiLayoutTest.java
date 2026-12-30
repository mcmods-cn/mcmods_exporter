package cn.mcmod.wiki.exporter.stage;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Vector4f;
import mezz.jei.api.forge.ForgeTypes;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static mezz.jei.api.recipe.RecipeIngredientRole.INPUT;
import static mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT;
import static org.junit.jupiter.api.Assertions.*;

/** Compiled and run with the published 9.7 API, independent of Fabric's common-api JAR. */
@SuppressWarnings("removal")
class ForgeJeiLayoutTest {
    private static final IIngredientType<String> TYPE = () -> String.class;
    private final List<String> draws = new ArrayList<>();

    private record Value(IIngredientType<String> getType, String getIngredient) implements ITypedIngredient<String> {
        @Override public <V> Optional<V> getIngredient(IIngredientType<V> type) {
            return type == getType ? Optional.of(type.getIngredientClass().cast(getIngredient)) : Optional.empty();
        }
    }

    private JeiLayoutCapture collector() {
        var runtime = (IJeiRuntime) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{IJeiRuntime.class},
            (self, method, args) -> {
                assertEquals("createTypedIngredient", method.getName());
                assertSame(TYPE, args[0]);
                return new Value(TYPE, (String) args[1]);
            });
        return new JeiLayoutCapture(runtime, new ForgeJeiPlatform(), failure -> fail(failure));
    }

    private IDrawable layer(String name) {
        return new IDrawable() {
            @Override public int getWidth() { return 80; }
            @Override public int getHeight() { return 56; }
            @Override public void draw(PoseStack pose, int x, int y) {
                var point = new Vector4f(x, y, 0, 1);
                point.transform(pose.last().pose());
                draws.add(name + ":" + Math.round(point.x()) + "," + Math.round(point.y()));
            }
        };
    }

    private abstract class Category implements IRecipeCategory<String> {
        @Override public ResourceLocation getUid() { return new ResourceLocation("fixture:forge"); }
        @Override public Class<String> getRecipeClass() { return String.class; }
        @Override public Component getTitle() { return new TextComponent("Forge"); }
        @Override public IDrawable getBackground() { return layer("base"); }
        @Override public IDrawable getIcon() { return null; }
    }

    @Test
    void legacyFluidOverlayAndCustomGroupUseSeparateSlotIndices() {
        var category = new Category() {
            @Override public void setIngredients(String recipe, IIngredients values) {
                values.setOutputLists(TYPE, List.of(List.of(recipe, "pigment")));
            }
            @Override public void setRecipe(IRecipeLayout layout, String recipe, IIngredients values) {
                var fluids = layout.getFluidStacks();
                assertSame(fluids, layout.getIngredientsGroup(ForgeTypes.FLUID_STACK));
                fluids.init(0, true, 7, 3, 12, 44, 8000, true, layer("overlay"));
                fluids.setBackground(0, layer("tank"));
                fluids.set(values);
                var group = layout.getIngredientsGroup(TYPE);
                group.init(0, false, 40, 8);
                group.set(values);
                assertEquals(List.of(recipe, "pigment"), group.getGuiIngredients().get(0).getAllIngredients());
            }
            @Override public void draw(String recipe, PoseStack pose, double x, double y) {
                assertEquals(-10000, x);
                assertEquals(-10000, y);
                layer("legacy").draw(pose);
            }
        };
        var layout = collector();
        layout.capture(category, "gas", JeiLayoutCapture.EMPTY_FOCUS);
        assertEquals(2, layout.slots().size());
        var tank = layout.slots().get(0);
        assertEquals(INPUT, tank.view().getRole());
        assertEquals(12, tank.rect().getWidth());
        assertEquals(44, tank.rect().getHeight());
        assertEquals(OUTPUT, layout.slots().get(1).view().getRole());
        layout.draw(category, "gas", category.getBackground(), new PoseStack(), 4);
        assertEquals(List.of("base:4,4", "tank:11,7", "legacy:4,4", "overlay:11,7"), draws);
    }

    @Test
    void builderUsesJeiNineIntCapacityAndHidesNamedSlotDuringDraw() {
        var category = new Category() {
            @Override public void setRecipe(IRecipeLayoutBuilder builder, String recipe, IFocusGroup focuses) {
                assertTrue(focuses.isEmpty());
                builder.addSlot(OUTPUT, 16, 5).setSlotName("tank").setBackground(layer("frame"), -1, -2)
                    .setFluidRenderer(8000, false, 12, 42).setOverlay(layer("scale"), 0, 1)
                    .addIngredients(TYPE, List.of(recipe, "slurry"));
            }
            @Override public void draw(String recipe, IRecipeSlotsView slots, PoseStack pose, double x, double y) {
                var slot = slots.findSlotByName("tank").orElseThrow();
                assertEquals(OUTPUT, slot.getRole());
                assertTrue(slot.getDisplayedIngredient().isEmpty());
                assertEquals(0, slot.getAllIngredients().count());
                layer("modern").draw(pose);
            }
        };
        var layout = collector();
        layout.capture(category, "gas", JeiLayoutCapture.EMPTY_FOCUS);
        var slot = layout.slots().get(0);
        assertEquals(16, slot.rect().getX());
        assertEquals(42, slot.rect().getHeight());
        assertEquals(List.of("gas", "slurry"), slot.view().getIngredients(TYPE).toList());
        layout.draw(category, "gas", category.getBackground(), new PoseStack(), 4);
        assertEquals(List.of("base:4,4", "frame:19,7", "modern:4,4", "scale:20,10"), draws);
    }
}
