package cn.mcmod.wiki.exporter.stage;

import com.mojang.blaze3d.systems.RenderSystem;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import mezz.jei.common.Internal;
import mezz.jei.common.gui.elements.OffsetDrawable;
import mezz.jei.common.util.ImmutableRect2i;
import mezz.jei.library.gui.ingredients.ICycler;
import mezz.jei.library.gui.ingredients.RecipeSlot;
import mezz.jei.library.ingredients.TypedIngredient;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.TooltipFlag;
import org.lwjgl.opengl.GL;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL11.*;

/** Compares JEI's actual slot draw path to an empty control in a hidden framebuffer. */
public final class JeiBackgroundPixels {
    private static final int WIDTH = 148;
    private static final int HEIGHT = 88;
    private static final ICycler FIRST = new ICycler() {
        @Override public <T> T getCycled(List<T> values) {
            return values.isEmpty() ? null : values.getFirst();
        }
    };

    public static void main(String[] args) {
        assertTrue(glfwInit(), "GLFW unavailable");
        glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 2);
        glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
        glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
        long window = glfwCreateWindow(WIDTH, HEIGHT, "JEI slot check", 0, 0);
        try {
            assertNotEquals(0, window, "OpenGL 3.2 unavailable");
            glfwMakeContextCurrent(window);
            GL.createCapabilities();
            RenderSystem.initRenderThread();
            verify(16);
            verify(58);
        } finally {
            Internal.setRuntime(null);
            if (window != 0) glfwDestroyWindow(window);
            glfwTerminate();
        }
    }

    private static void verify(int height) {
        var manager = service(IIngredientManager.class, "getIngredientRenderer", new Marker(height));
        Internal.setRuntime(service(IJeiRuntime.class, "getIngredientManager", manager));
        var item = TypedIngredient.<String>createUnvalidated(() -> String.class, "original");
        var override = TypedIngredient.<String>createUnvalidated(() -> String.class, "override");
        var rect = new ImmutableRect2i(94, 12, 16, height);
        var frame = new OffsetDrawable(new Frame(height + 2), -1, -1);
        var empty = new RecipeSlot(RecipeIngredientRole.INPUT, rect, FIRST, List.of(), List.of(),
            List.of(), frame, null, null, null);
        var slot = new RecipeSlot(RecipeIngredientRole.INPUT, rect, FIRST, List.of(), List.of(item),
            List.of(item), frame, null, null, null);
        slot.createDisplayOverrides().addTypedIngredients(List.of(override));
        int[] control = draw(empty);
        int[] filled = draw(slot);
        int changed = 0;
        int colored = 0;
        for (int i = 0; i < control.length; i++) {
            if (control[i] != filled[i]) changed++;
            if (control[i] != 0) colored++;
        }
        assertEquals(16 * height, changed, "positive control");
        assertEquals(18 * (height + 2), colored, "frame");
        JeiRecipeGuiStage.suppressIngredient(slot);
        assertArrayEquals(control, draw(slot));
        assertEquals(List.of(item), slot.getAllIngredients().toList());
        System.out.printf("16x%d slot, %d ingredient pixels removed, zero mismatches%n", height, changed);
    }

    private static int[] draw(RecipeSlot slot) {
        glClearColor(0, 0, 0, 0);
        glClear(GL_COLOR_BUFFER_BIT);
        // Both fixtures draw via GL and require no game instance or GUI sprite atlas.
        slot.draw(null);
        int[] pixels = new int[WIDTH * HEIGHT];
        glReadPixels(0, 0, WIDTH, HEIGHT, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        assertEquals(GL_NO_ERROR, glGetError());
        return pixels;
    }

    private static void fill(int x, int y, int width, int height, float red, float blue) {
        glEnable(GL_SCISSOR_TEST);
        glScissor(x, y, width, height);
        glClearColor(red, 0, blue, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        glDisable(GL_SCISSOR_TEST);
    }

    private record Frame(int getHeight) implements IDrawable {
        @Override public int getWidth() { return 18; }
        @Override public void draw(GuiGraphics graphics, int x, int y) {
            fill(x, y, getWidth(), getHeight, 0, 1);
        }
    }

    @SuppressWarnings("removal")
    private record Marker(int height) implements IIngredientRenderer<String> {
        @Override public List<Component> getTooltip(String value, TooltipFlag flag) { return List.of(); }
        @Override public void render(GuiGraphics graphics, String value) { fail("Missing slot position"); }
        @Override public void render(GuiGraphics graphics, String value, int x, int y) {
            fill(x, y, 16, height, 1, 0);
        }
    }

    private static <T> T service(Class<T> type, String operation, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (method.getName().equals(operation)) return result;
            throw new AssertionError(method);
        }));
    }
}
