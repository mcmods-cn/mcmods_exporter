package cn.mcmod.wiki.exporter.render;

import cn.mcmod.wiki.exporter.util.ExportFiles;
import cn.mcmod.wiki.exporter.util.ProbabilityText;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Matrix4f;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

public final class OffscreenRenderer {
    private static final long PNG_SIGNATURE = 0x89504e470d0a1a0aL;
    private static final int PNG_HEADER = 0x49484452; // IHDR
    private static final int PNG_HEADER_BYTES = 13;
    private static final int PNG_DATA = 0x49444154; // IDAT
    private static final int PNG_END = 0x49454e44; // IEND
    private static final int PNG_END_CRC = 0xae426082;
    private static final int MAX_PNG_CHUNKS = 64;

    private OffscreenRenderer() {
    }

    public static void renderItem(ItemStack stack, int size, Path output) throws Exception {
        renderGui(size, size, 16, 16, output, pose ->
            Minecraft.getInstance().getItemRenderer().renderAndDecorateFakeItem(stack, 0, 0));
    }

    public static void renderEntity(LivingEntity entity, int size, Path output) throws Exception {
        float largestDimension = Math.max(entity.getBbWidth(), entity.getBbHeight());
        int scale = Math.max(1, Math.min(70, Math.round(68.0F / Math.max(0.1F, largestDimension))));
        renderGui(size, size, 100, 100, output, pose ->
            InventoryScreen.renderEntityInInventory(50, 91, scale, 65.0F, -20.0F, entity)
        );
    }

    public static void renderGui(
        int pixelWidth,
        int pixelHeight,
        int logicalWidth,
        int logicalHeight,
        Path output,
        Consumer<PoseStack> renderer
    ) throws Exception {
        RenderSystem.assertThread(RenderSystem::isOnRenderThread);
        Minecraft minecraft = Minecraft.getInstance();
        renderFrame(minecraft.getMainRenderTarget(), minecraft.renderBuffers().bufferSource()::endBatch,
            pixelWidth, pixelHeight, logicalWidth, logicalHeight, output, renderer);
    }

    static void renderFrame(
        RenderTarget main, Runnable flush, int pixelWidth, int pixelHeight, int logicalWidth, int logicalHeight,
        Path output, Consumer<PoseStack> renderer
    ) throws IOException {
        flush.run();
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        RenderSystem.activeTexture(GL13.GL_TEXTURE0);
        int texture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean textured = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        float[] color = new float[4];
        GL11.glGetFloatv(GL11.GL_CURRENT_COLOR, color);
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        float[] clearColor = new float[4];
        GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clearColor);
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        int[] box = new int[4];
        if (scissor) GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, box);
        int src = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        int dst = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        int dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        int depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        RenderTarget target = null;
        RenderSystem.matrixMode(GL11.GL_PROJECTION);
        RenderSystem.pushMatrix();
        RenderSystem.matrixMode(GL11.GL_MODELVIEW);
        RenderSystem.pushMatrix();
        try {
            RenderSystem.disableScissor();
            RenderSystem.depthMask(true);
            target = new RenderTarget(pixelWidth, pixelHeight, true, Minecraft.ON_OSX);
            target.setClearColor(0, 0, 0, 0);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);
            RenderSystem.matrixMode(GL11.GL_PROJECTION);
            RenderSystem.loadIdentity();
            RenderSystem.multMatrix(guiProjection(logicalWidth, logicalHeight));
            RenderSystem.matrixMode(GL11.GL_MODELVIEW);
            RenderSystem.loadIdentity();
            RenderSystem.translatef(0, 0, -11000);
            RenderSystem.enableTexture();
            RenderSystem.color4f(1, 1, 1, 1);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            try {
                renderer.accept(new PoseStack());
            } finally {
                flush.run();
            }
            if (output != null) {
                try (NativeImage image = new NativeImage(target.width, target.height, false)) {
                    captureWithAlpha(target, image);
                    writePng(image, output);
                }
            }
        } finally {
            RenderSystem.matrixMode(GL11.GL_MODELVIEW);
            RenderSystem.popMatrix();
            RenderSystem.matrixMode(GL11.GL_PROJECTION);
            RenderSystem.popMatrix();
            RenderSystem.matrixMode(matrixMode);
            if (target != null) target.destroyBuffers();
            main.bindWrite(false);
            RenderSystem.viewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            RenderSystem.clearColor(clearColor[0], clearColor[1], clearColor[2], clearColor[3]);
            RenderSystem.activeTexture(GL13.GL_TEXTURE0);
            RenderSystem.bindTexture(texture);
            if (textured) RenderSystem.enableTexture(); else RenderSystem.disableTexture();
            RenderSystem.activeTexture(active);
            RenderSystem.color4f(color[0], color[1], color[2], color[3]);
            RenderSystem.blendFuncSeparate(src, dst, srcAlpha, dstAlpha);
            if (blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
            if (depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
            RenderSystem.depthMask(depthMask);
            RenderSystem.depthFunc(depthFunc);
            if (cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
            if (scissor) RenderSystem.enableScissor(box[0], box[1], box[2], box[3]);
            else RenderSystem.disableScissor();
        }
    }

    static Matrix4f guiProjection(int width, int height) {
        // 1.16's four-argument matrix has a bottom-left origin. Flip clip-space Y
        // to get the same orientation as the client's GUI glOrtho(0, width, height, 0, ...).
        Matrix4f projection = Matrix4f.createScaleMatrix(1, -1, 1);
        projection.multiply(Matrix4f.orthographic(width, height, 1000, 21000));
        return projection;
    }

    public static List<ProbabilityText.Draw> renderJei(
        int width, int height, int scale, Path output, Consumer<PoseStack> renderer
    ) throws Exception {
        try (JeiRenderScope scope = new JeiRenderScope()) {
            renderGui(Math.multiplyExact(width, scale), Math.multiplyExact(height, scale), width, height, output, renderer);
            return scope.labels();
        }
    }

    static void writePng(NativeImage image, Path output) throws IOException {
        ExportFiles.replace(output, temporary -> {
            image.writeToFile(temporary);
            requireCompletePng(temporary);
        });
    }

    static void requireCompletePng(Path file) throws IOException {
        // Minecraft's PNG callback ignores a successful short write.
        // Check the framing from the signature without reading image data.
        ByteBuffer header = ByteBuffer.allocate(Long.BYTES + 2 * Integer.BYTES);
        try (SeekableByteChannel channel = Files.newByteChannel(file)) {
            readPngHeader(channel, header, header.capacity());
            if (header.getLong() != PNG_SIGNATURE
                || header.getInt() != PNG_HEADER_BYTES
                || header.getInt() != PNG_HEADER) {
                throw new IOException("Invalid encoded PNG header");
            }
            channel.position(channel.position() + PNG_HEADER_BYTES + Integer.BYTES);
            long size = channel.size();
            boolean hasData = false;
            for (int chunk = 1; chunk < MAX_PNG_CHUNKS; chunk++) {
                readPngHeader(channel, header, 2 * Integer.BYTES);
                int bytes = header.getInt();
                int type = header.getInt();
                long offset = channel.position();
                long next = offset + (long) bytes + Integer.BYTES;
                if (bytes < 0 || next < offset || next > size) {
                    break;
                }
                if (type == PNG_END) {
                    if (hasData && bytes == 0 && next == size) {
                        readPngHeader(channel, header, Integer.BYTES);
                        if (header.getInt() == PNG_END_CRC) {
                            return;
                        }
                    }
                    break;
                }
                hasData |= type == PNG_DATA && bytes > 0;
                channel.position(next);
            }
        }
        throw new IOException("Incomplete encoded PNG");
    }

    private static void readPngHeader(SeekableByteChannel channel, ByteBuffer buffer, int bytes) throws IOException {
        buffer.clear().limit(bytes);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) <= 0) {
                throw new IOException("Incomplete encoded PNG");
            }
        }
        buffer.flip();
    }

    private static void captureWithAlpha(RenderTarget target, NativeImage image) {
        RenderSystem.bindTexture(target.getColorTextureId());
        // Screenshot.takeScreenshot(..., true) forces every alpha byte to 255.
        // Download directly so the transparent framebuffer clear remains transparent in the PNG.
        image.downloadTexture(0, false);
        image.flipY();
    }
}
