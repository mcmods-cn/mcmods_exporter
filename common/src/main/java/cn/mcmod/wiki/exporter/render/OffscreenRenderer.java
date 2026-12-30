package cn.mcmod.wiki.exporter.render;

import cn.mcmod.wiki.exporter.util.ExportFiles;
import cn.mcmod.wiki.exporter.util.ProbabilityText;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.ProjectionType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

public final class OffscreenRenderer {
    private static final long PNG_SIGNATURE = 0x89504e470d0a1a0aL;
    private static final int PNG_HEADER = 0x49484452; // IHDR
    private static final int PNG_HEADER_BYTES = 13;
    private static final int PNG_DATA = 0x49444154; // IDAT
    private static final int PNG_END = 0x49454e44; // IEND
    private static final int PNG_END_CRC = 0xae426082;
    private static final int MAX_PNG_CHUNKS = 64;

    // RenderStateShard.MAIN_TARGET rebinds Minecraft's target before each batch in 1.21.4.
    // Redirect that lookup only while the render thread draws this export pass.
    private static final ThreadLocal<RenderTarget> CAPTURE_TARGET = new ThreadLocal<>();

    public static RenderTarget captureTarget() {
        return CAPTURE_TARGET.get();
    }

    private OffscreenRenderer() {
    }

    public static void renderItem(ItemStack stack, int size, Path output) throws Exception {
        // GuiGraphics delegates to ItemModelResolver.updateForTopItem in GUI context,
        // including composite, conditional, range and special item models.
        renderGui(size, size, 16, 16, output, graphics -> graphics.renderFakeItem(stack, 0, 0));
    }

    public static void renderEntity(LivingEntity entity, int size, Path output) throws Exception {
        float largestDimension = Math.max(entity.getBbWidth(), entity.getBbHeight());
        int scale = Math.max(1, Math.min(70, Math.round(68.0F / Math.max(0.1F, largestDimension))));
        renderGuiInternal(
            size,
            size,
            100,
            100,
            output,
            true,
            graphics -> graphics,
            graphics -> renderEntityWithoutWindowScissor(graphics, entity, scale)
        );
    }

    public static void renderGui(
        int pixelWidth,
        int pixelHeight,
        int logicalWidth,
        int logicalHeight,
        Path output,
        Consumer<GuiGraphics> renderer
    ) throws Exception {
        renderGuiInternal(
            pixelWidth,
            pixelHeight,
            logicalWidth,
            logicalHeight,
            output,
            false,
            graphics -> graphics,
            renderer
        );
    }

    /**
     * Runs a JEI layout once and records probability labels drawn by the category.
     * The labels themselves are suppressed so this same path can also produce a
     * recipe-independent template background.
     */
    public static List<ProbabilityText.Draw> captureProbabilityText(
        int logicalWidth,
        int logicalHeight,
        Consumer<GuiGraphics> renderer
    ) throws Exception {
        return renderGuiInternal(
            Math.max(1, logicalWidth),
            Math.max(1, logicalHeight),
            logicalWidth,
            logicalHeight,
            null,
            false,
            graphics -> new ProbabilityCapturingGuiGraphics(
                Minecraft.getInstance(),
                Minecraft.getInstance().renderBuffers().bufferSource()
            ),
            renderer
        );
    }

    public static void renderGuiSuppressingProbabilityText(
        int pixelWidth,
        int pixelHeight,
        int logicalWidth,
        int logicalHeight,
        Path output,
        Consumer<GuiGraphics> renderer
    ) throws Exception {
        renderGuiInternal(
            pixelWidth,
            pixelHeight,
            logicalWidth,
            logicalHeight,
            output,
            false,
            graphics -> new ProbabilityCapturingGuiGraphics(
                Minecraft.getInstance(),
                Minecraft.getInstance().renderBuffers().bufferSource()
            ),
            renderer
        );
    }

    private static List<ProbabilityText.Draw> renderGuiInternal(
        int pixelWidth,
        int pixelHeight,
        int logicalWidth,
        int logicalHeight,
        Path output,
        boolean requireVisiblePixels,
        Function<GuiGraphics, GuiGraphics> graphicsFactory,
        Consumer<GuiGraphics> renderer
    ) throws Exception {
        RenderSystem.assertOnRenderThread();
        Minecraft minecraft = Minecraft.getInstance();
        RenderTarget previous = CAPTURE_TARGET.get();
        RenderTarget mainTarget = minecraft.getMainRenderTarget();
        TextureTarget target = new TextureTarget(pixelWidth, pixelHeight, true);
        Matrix4fStack modelView = RenderSystem.getModelViewStack();
        RenderSystem.backupProjectionMatrix();
        modelView.pushMatrix();
        try {
            target.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
            target.clear();
            target.bindWrite(true);
            CAPTURE_TARGET.set(target);
            RenderSystem.setProjectionMatrix(
                new Matrix4f().setOrtho(0.0F, logicalWidth, logicalHeight, 0.0F, 1000.0F, 21000.0F),
                ProjectionType.ORTHOGRAPHIC
            );
            modelView.identity();
            modelView.translate(0.0F, 0.0F, -11000.0F);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableDepthTest();

            GuiGraphics graphics = graphicsFactory.apply(
                new GuiGraphics(minecraft, minecraft.renderBuffers().bufferSource())
            );
            renderer.accept(graphics);
            graphics.flush();

            if (output != null) {
                try (NativeImage image = new NativeImage(target.width, target.height, false)) {
                    captureWithAlpha(target, image);
                    if (requireVisiblePixels && !hasVisiblePixels(image)) {
                        throw new IllegalStateException("Offscreen entity render produced a fully transparent image");
                    }
                    writePng(image, output);
                }
            }
            if (graphics instanceof ProbabilityCapturingGuiGraphics capturing) {
                return List.copyOf(capturing.probabilityDraws());
            }
            return List.of();
        } finally {
            if (previous == null) CAPTURE_TARGET.remove();
            else CAPTURE_TARGET.set(previous);
            modelView.popMatrix();
            RenderSystem.restoreProjectionMatrix();
            target.destroyBuffers();
            mainTarget.bindWrite(true);
            RenderSystem.viewport(0, 0, mainTarget.viewWidth, mainTarget.viewHeight);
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
        try (var channel = Files.newByteChannel(file)) {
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

    /**
     * Minecraft 1.21's follows-mouse helper enables a scissor rectangle using the
     * main window dimensions. That rectangle does not map to our small offscreen
     * framebuffer and clips the entity completely, so invoke the lower-level
     * renderer with a fixed oblique pose instead.
     */
    private static void renderEntityWithoutWindowScissor(
        GuiGraphics graphics,
        LivingEntity entity,
        int scale
    ) {
        float oldBodyRotation = entity.yBodyRot;
        float oldYaw = entity.getYRot();
        float oldPitch = entity.getXRot();
        float oldHeadRotation = entity.yHeadRot;
        float oldPreviousHeadRotation = entity.yHeadRotO;

        float yawAngle = (float) Math.atan((50.0F - 65.0F) / 40.0F);
        float pitchAngle = (float) Math.atan((50.0F + 20.0F) / 40.0F);
        Quaternionf cameraRotation = new Quaternionf()
            .rotateX(pitchAngle * 20.0F * ((float) Math.PI / 180.0F));
        Quaternionf entityRotation = new Quaternionf()
            .rotateZ((float) Math.PI)
            .mul(cameraRotation);

        try {
            entity.yBodyRot = 180.0F + yawAngle * 20.0F;
            entity.setYRot(180.0F + yawAngle * 40.0F);
            entity.setXRot(-pitchAngle * 20.0F);
            entity.yHeadRot = entity.getYRot();
            entity.yHeadRotO = entity.getYRot();

            float entityScale = Math.max(0.0001F, entity.getScale());
            InventoryScreen.renderEntityInInventory(
                graphics,
                50.0F,
                50.0F,
                scale / entityScale,
                new Vector3f(0.0F, entity.getBbHeight() / 2.0F, 0.0F),
                entityRotation,
                cameraRotation,
                entity
            );
        } finally {
            entity.yBodyRot = oldBodyRotation;
            entity.setYRot(oldYaw);
            entity.setXRot(oldPitch);
            entity.yHeadRot = oldHeadRotation;
            entity.yHeadRotO = oldPreviousHeadRotation;
        }
    }

    static boolean hasVisiblePixels(NativeImage image) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if ((image.getPixel(x, y) >>> 24) != 0) {
                    return true;
                }
            }
        }
        return false;
    }
}
