package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonObject;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotDrawablesView;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.gui.inputs.RecipeSlotUnderMouse;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.common.Internal;
import mezz.jei.common.util.ImmutableRect2i;
import mezz.jei.library.gui.ingredients.ICycler;
import mezz.jei.library.gui.ingredients.RecipeSlot;
import mezz.jei.library.ingredients.TypedIngredient;
import net.minecraft.client.gui.navigation.ScreenPosition;
import net.minecraft.client.renderer.Rect2i;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class JeiLayoutRuntimeTest {
    private static final ICycler FIRST = new ICycler() {
        @Override public <T> T getCycled(List<T> values) {
            return values.isEmpty() ? null : values.getFirst();
        }
    };

    private static RecipeSlot slot(int x, int y, int width, int height, ITypedIngredient<?> ingredient) {
        return new RecipeSlot(RecipeIngredientRole.INPUT, new ImmutableRect2i(x, y, width, height),
            FIRST, List.of(), List.of(ingredient), List.of(ingredient), null, null, null, null);
    }

    @Test
    void mapsEveryJei20RoleToAV0102SlotIdentity() {
        assertEquals(List.of("input", "output", "catalyst", "render_only"),
            java.util.Arrays.stream(RecipeIngredientRole.values()).map(JeiRecipeGuiStage::wireRole).toList());
    }

    @Test
    void clearsPreexistingCategoryOverrideButKeepsOriginalAlternatives() {
        var original = TypedIngredient.<String>createUnvalidated(() -> String.class, "original");
        var override = TypedIngredient.<String>createUnvalidated(() -> String.class, "override");
        var slot = slot(8, 12, 16, 16, original);
        var manager = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{IIngredientManager.class},
            (proxy, method, args) -> { throw new AssertionError(method); });
        var runtime = (IJeiRuntime) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{IJeiRuntime.class},
            (proxy, method, args) -> {
                if (method.getName().equals("getIngredientManager")) return manager;
                throw new AssertionError(method);
            });
        Internal.setRuntime(runtime);
        try {
            slot.createDisplayOverrides().addTypedIngredients(List.of(override));
            assertEquals("override", slot.getDisplayedIngredient().orElseThrow().getIngredient());
            JeiRecipeGuiStage.suppressIngredient(slot);
            assertTrue(slot.getDisplayedIngredient().isEmpty());
            assertEquals(List.of(original), slot.getAllIngredients().toList());
            slot.clearDisplayOverrides();
            assertSame(original, slot.getDisplayedIngredient().orElseThrow());
        } finally {
            Internal.setRuntime(null);
        }
    }

    @Test
    void translatesWidgetTankAndLeavesScrolledOutSlotsUnpositioned() {
        var ingredient = TypedIngredient.<String>createUnvalidated(() -> String.class, "fluid");
        var direct = slot(0, 0, 16, 16, ingredient);
        var tank = slot(3, 7, 16, 58, ingredient);
        var outside = slot(3, 81, 16, 58, ingredient);
        var layout = (IRecipeLayoutDrawable<?>) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{IRecipeLayoutDrawable.class, IRecipeExtrasBuilder.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getRecipeSlotsView" -> (IRecipeSlotsView) () -> List.of(direct, tank, outside);
                case "getRecipeSlots" -> (IRecipeSlotDrawablesView) () -> List.of(direct);
                case "getRect" -> new Rect2i(4, 4, 100, 80);
                case "getSlotUnderMouse" -> tank.isMouseOver((double) args[0] - 32, (double) args[1] - 9)
                    ? Optional.of(new RecipeSlotUnderMouse(tank, 32, 9)) : Optional.empty();
                default -> throw new AssertionError(method);
            });
        var offsets = JeiRecipeGuiStage.slotOffsets(layout);
        assertEquals(new ScreenPosition(4, 4), offsets.get(direct));
        assertFalse(offsets.containsKey(outside));
        JsonObject slot = new JsonObject();
        JeiRecipeGuiStage.writeSlotGeometry(slot, tank, offsets.get(tank));
        var rect = slot.getAsJsonObject("rect");
        assertEquals(rect, slot.get("visual_rect"));
        assertEquals(35, rect.get("x").getAsInt());
        assertEquals(16, rect.get("y").getAsInt());
        assertEquals(58, rect.get("height").getAsInt());
    }
}
