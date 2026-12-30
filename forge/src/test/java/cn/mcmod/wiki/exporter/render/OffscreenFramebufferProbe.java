package cn.mcmod.wiki.exporter.render;

import cn.mcmod.wiki.exporter.util.ProbabilityText;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import javax.imageio.ImageIO;

/** Optional test on a desktop with a compatibility-profile OpenGL driver. */
public final class OffscreenFramebufferProbe {
    @FunctionalInterface
    public interface FrameTest {
        void run(OffscreenFramebufferProbe probe) throws Exception;
    }

    private final RenderTarget main;

    private OffscreenFramebufferProbe(RenderTarget main) {
        this.main = main;
    }

    public List<ProbabilityText.Draw> render(int width, int height, int scale, Path output,
                                              Consumer<PoseStack> draw) throws Exception {
        try (JeiRenderScope scope = new JeiRenderScope()) {
            OffscreenRenderer.renderFrame(main, () -> {}, width * scale, height * scale, width, height, output, draw);
            return scope.labels();
        }
    }

    public static void check(Path png, FrameTest test) throws Exception {
        if (!GLFW.glfwInit()) throw new AssertionError("GLFW unavailable");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long window = GLFW.glfwCreateWindow(96, 64, "Export framebuffer test", 0, 0);
        if (window == 0) throw new AssertionError("No OpenGL context");
        try {
            GLFW.glfwMakeContextCurrent(window);
            RenderSystem.initRenderThread();
            RenderSystem.beginInitialization();
            RenderSystem.initGameThread(false);
            GlStateManager._init_fbo(GL.createCapabilities());
            RenderTarget main = new RenderTarget(96, 64, true, false);
            try {
                main.bindWrite(true);
                int before = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
                OffscreenRenderer.renderFrame(main, () -> {}, 37, 19, 37, 19, png, pose -> {
                    RenderSystem.disableTexture();
                    RenderSystem.disableCull();
                    RenderSystem.color4f(1, 0, 0, 1);
                    GL11.glRecti(2, 1, 7, 4);
                    RenderSystem.color4f(0, 0, 1, 1);
                    GL11.glRecti(28, 12, 37, 19);
                });
                BufferedImage image = ImageIO.read(png.toFile());
                if (image.getWidth() != 37 || image.getHeight() != 19) throw new AssertionError("size");
                for (int y = 0; y < 19; y++) {
                    for (int x = 0; x < 37; x++) {
                        int expected = x >= 2 && x < 7 && y >= 1 && y < 4 ? 0xffff0000
                            : x >= 28 && y >= 12 ? 0xff0000ff : 0;
                        if (image.getRGB(x, y) != expected) {
                            throw new AssertionError("pixel " + x + "," + y + " was " + Integer.toHexString(image.getRGB(x, y)));
                        }
                    }
                }
                try {
                    OffscreenRenderer.renderFrame(main, () -> {}, 11, 8, 11, 8, null, pose -> {
                        throw new IllegalArgumentException("category failure");
                    });
                    throw new AssertionError("exception swallowed");
                } catch (IllegalArgumentException expected) {
                    if (!"category failure".equals(expected.getMessage())) throw expected;
                }
                if (GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING) != before) throw new AssertionError("restore");
                test.run(new OffscreenFramebufferProbe(main));
                int error = GL11.glGetError();
                if (error != GL11.GL_NO_ERROR) throw new AssertionError("GL error " + error);
                System.out.println("PASS 703 RGBA pixels and framebuffer restoration on " + GL11.glGetString(GL11.GL_RENDERER));
            } finally {
                main.destroyBuffers();
            }
        } finally {
            GLFW.glfwDestroyWindow(window);
            GLFW.glfwTerminate();
        }
    }
}
