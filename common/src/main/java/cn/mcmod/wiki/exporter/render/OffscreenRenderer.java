package cn.mcmod.wiki.exporter.render;

import cn.mcmod.wiki.exporter.util.ExportFiles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.EXTFramebufferObject;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Path;

/** Client-thread only. The GUI projection deliberately ignores the window's GUI scale. */
public final class OffscreenRenderer {
    private OffscreenRenderer() {}

    public static void renderItem(ItemStack stack, int size, Path path) throws IOException {
        renderGui(size, size, 16, 16, path, () -> {
            RenderHelper.enableGUIStandardItemLighting();
            Minecraft.getMinecraft().getRenderItem().renderItemAndEffectIntoGUI(stack, 0, 0);
        });
    }

    public static void renderEntity(EntityLivingBase entity, int size, Path path) throws IOException {
        RenderManager manager = Minecraft.getMinecraft().getRenderManager();
        boolean shadows = manager.isRenderShadow();
        float previous = manager.playerViewY;
        float lightX = OpenGlHelper.lastBrightnessX, lightY = OpenGlHelper.lastBrightnessY;
        try {
            manager.setRenderShadow(false);
            manager.setPlayerViewY(180);
            // A collision box can be much smaller than a mesh (horns, wings, long tails).
            // Measure the actual alpha silhouette and leave a consistent margin on all four sides.
            int sample = Math.min(4096, size * 2);
            float scale = sample * .55f / Math.max(.25f, Math.max(entity.height, entity.width * 1.42f));
            for (int attempt = 0; attempt < 4; attempt++, scale *= .55f) {
                float zoom = scale;
                BufferedImage frame = capture(sample, sample, sample, sample, () -> {
                    GlStateManager.translate(sample * .5f, sample * .5f, 0);
                    GlStateManager.scale(-zoom, zoom, zoom);
                    GlStateManager.rotate(180, 0, 0, 1);
                    RenderHelper.enableStandardItemLighting();
                    GlStateManager.rotate(15, 1, 0, 0);
                    GlStateManager.rotate(-35, 0, 1, 0);
                    GlStateManager.translate(0, -entity.height * .5f, 0);
                    GlStateManager.enableRescaleNormal();
                    OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 240, 240);
                    manager.renderEntity(entity, 0, 0, 0, 0, 0, false);
                });
                BufferedImage result = fitEntity(frame, size);
                if (result != null) {
                    write(result, path);
                    return;
                }
            }
            throw new IOException("No unobstructed entity silhouette");
        } finally {
            OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, lightX, lightY);
            manager.setPlayerViewY(previous);
            manager.setRenderShadow(shadows);
        }
    }

    static BufferedImage fitEntity(BufferedImage frame, int size) {
        int width = frame.getWidth(), height = frame.getHeight();
        int left = width, right = -1, top = height, bottom = -1;
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            if ((frame.getRGB(x, y) >>> 24) == 0) continue;
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }
        if (right < left || left == 0 || top == 0 || right == width - 1 || bottom == height - 1) return null;
        double ratio = .92 * size / Math.max(right - left + 1, bottom - top + 1);
        int w = Math.max(1, (int) Math.round((right - left + 1) * ratio));
        int h = Math.max(1, (int) Math.round((bottom - top + 1) * ratio));
        int x = (size - w) / 2, y = (size - h) / 2;
        BufferedImage result = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D g = result.createGraphics();
        try {
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(frame, x, y, x + w, y + h, left, top, right + 1, bottom + 1, null);
        } finally {
            g.dispose();
        }
        return result;
    }

    public static void renderGui(int width, int height, int logicalW, int logicalH, Path output, Runnable draw)
            throws IOException {
        write(capture(width, height, logicalW, logicalH, draw), output);
    }

    public static BufferedImage renderJei(int width, int height, Runnable draw) {
        return capture(width, height, width, height, draw);
    }

    private static BufferedImage capture(int width, int height, int logicalW, int logicalH, Runnable draw) {
        if (!OpenGlHelper.isFramebufferEnabled()) throw new IllegalStateException("Framebuffer support required");
        if (width <= 0 || height <= 0 || (long) width * height > 16777216L) {
            throw new IllegalArgumentException("Invalid framebuffer dimensions");
        }
        ByteBuffer buffer = BufferUtils.createByteBuffer(width * height * 4);
        isolated(() -> {
            Framebuffer target = new Framebuffer(width, height, true);
            try {
                target.setFramebufferColor(0, 0, 0, 0);
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GlStateManager.colorMask(true, true, true, true);
                GlStateManager.depthMask(true);
                target.framebufferClear();
                target.bindFramebuffer(true);
                GlStateManager.matrixMode(GL11.GL_PROJECTION);
                GlStateManager.loadIdentity();
                GlStateManager.ortho(0, logicalW, logicalH, 0, -2000, 2000);
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                GlStateManager.loadIdentity();
                GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
                GlStateManager.enableTexture2D();
                GlStateManager.disableLighting();
                GlStateManager.disableFog();
                GlStateManager.enableDepth();
                GlStateManager.depthFunc(GL11.GL_LEQUAL);
                GlStateManager.enableAlpha();
                GlStateManager.alphaFunc(GL11.GL_GREATER, 0);
                GlStateManager.enableBlend();
                GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                    GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GlStateManager.color(1, 1, 1, 1);
                draw.run();
                target.bindFramebuffer(true);
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
                GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
                GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
                GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS, 0);
                GL11.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buffer);
            } finally {
                target.deleteFramebuffer();
            }
        });
        return flip(buffer, width, height);
    }

    public static void isolated(Runnable draw) {
        int previous = GL11.glGetInteger(EXTFramebufferObject.GL_FRAMEBUFFER_BINDING_EXT);
        int mode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        int projection = GL11.glGetInteger(GL11.GL_PROJECTION_STACK_DEPTH);
        int model = GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH);
        int texture = GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH);
        int unit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
        for (int m : new int[]{GL11.GL_TEXTURE, GL11.GL_PROJECTION, GL11.GL_MODELVIEW}) {
            GL11.glMatrixMode(m);
            GL11.glPushMatrix();
        }
        try {
            draw.run();
        } finally {
            GlStateManager.setActiveTexture(unit);
            unwind(GL11.GL_MODELVIEW, GL11.GL_MODELVIEW_STACK_DEPTH, model);
            unwind(GL11.GL_PROJECTION, GL11.GL_PROJECTION_STACK_DEPTH, projection);
            unwind(GL11.GL_TEXTURE, GL11.GL_TEXTURE_STACK_DEPTH, texture);
            GL11.glMatrixMode(mode);
            GL11.glPopClientAttrib();
            GL11.glPopAttrib();
            OpenGlHelper.glBindFramebuffer(OpenGlHelper.GL_FRAMEBUFFER, previous);
            syncCache(unit);
        }
    }

    private static void unwind(int mode, int key, int oldDepth) {
        GL11.glMatrixMode(mode);
        for (int depth = GL11.glGetInteger(key); depth > oldDepth; depth--) GL11.glPopMatrix();
    }

    // glPopAttrib restores the driver, but Minecraft also caches state on the Java side.
    private static void syncCache(int active) {
        for (int unit : new int[]{OpenGlHelper.lightmapTexUnit, OpenGlHelper.defaultTexUnit, active}) {
            GlStateManager.setActiveTexture(unit);
            if (GL11.glIsEnabled(GL11.GL_TEXTURE_2D)) GlStateManager.enableTexture2D(); else GlStateManager.disableTexture2D();
            GlStateManager.bindTexture(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        }
        if (GL11.glIsEnabled(GL11.GL_BLEND)) GlStateManager.enableBlend(); else GlStateManager.disableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),
            GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        if (GL11.glIsEnabled(GL11.GL_ALPHA_TEST)) GlStateManager.enableAlpha(); else GlStateManager.disableAlpha();
        GlStateManager.alphaFunc(GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC), GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        if (GL11.glIsEnabled(GL11.GL_DEPTH_TEST)) GlStateManager.enableDepth(); else GlStateManager.disableDepth();
        GlStateManager.depthMask(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        GlStateManager.depthFunc(GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
        if (GL11.glIsEnabled(GL11.GL_LIGHTING)) GlStateManager.enableLighting(); else GlStateManager.disableLighting();
        for (int i = 0; i < 8; i++) {
            if (GL11.glIsEnabled(GL11.GL_LIGHT0 + i)) GlStateManager.enableLight(i); else GlStateManager.disableLight(i);
        }
        if (GL11.glIsEnabled(GL11.GL_FOG)) GlStateManager.enableFog(); else GlStateManager.disableFog();
        if (GL11.glIsEnabled(GL11.GL_CULL_FACE)) GlStateManager.enableCull(); else GlStateManager.disableCull();
        if (GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL)) GlStateManager.enableColorMaterial(); else GlStateManager.disableColorMaterial();
        if (GL11.glIsEnabled(GL12.GL_RESCALE_NORMAL)) GlStateManager.enableRescaleNormal(); else GlStateManager.disableRescaleNormal();
        GlStateManager.shadeModel(GL11.glGetInteger(GL11.GL_SHADE_MODEL));
        FloatBuffer rgba = BufferUtils.createFloatBuffer(16);
        GL11.glGetFloat(GL11.GL_CURRENT_COLOR, rgba);
        GlStateManager.color(rgba.get(0), rgba.get(1), rgba.get(2), rgba.get(3));
    }

    static BufferedImage flip(ByteBuffer rgba, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) {
                int r = rgba.get() & 255, g = rgba.get() & 255, b = rgba.get() & 255, a = rgba.get() & 255;
                image.setRGB(x, y, a << 24 | r << 16 | g << 8 | b);
            }
        }
        return image;
    }

    public static void write(BufferedImage image, Path output) throws IOException {
        ExportFiles.replace(output, temporary -> {
            if (!ImageIO.write(image, "PNG", temporary.toFile())) throw new IOException("No PNG codec");
        });
    }
}
