package cn.mcmod.wiki.exporter.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Matrix4f;
import com.mojang.math.Vector4f;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OffscreenRendererTest {
    @Test
    void projectionMapsLogicalTopLeftToGlTopLeftIndependentlyOfDisplayScale() {
        Matrix4f projection = OffscreenRenderer.guiProjection(128, 64);
        Vector4f origin = new Vector4f(0, 0, -11000, 1);
        Vector4f end = new Vector4f(128, 64, -11000, 1);
        origin.transform(projection);
        end.transform(projection);
        assertEquals(-1, origin.x());
        assertEquals(1, origin.y());
        assertEquals(1, end.x());
        assertEquals(-1, end.y());
    }

    @Test
    void capturesTransformedLabelsOnlyInsideJeiAndRestoresScopeAfterFailure() {
        PoseStack pose = new PoseStack();
        pose.translate(4, 8, 0);
        pose.scale(2, 2, 1);
        Matrix4f matrix = pose.last().pose();
        assertFalse(JeiRenderScope.capture("75%", 5, 12, matrix));
        assertThrows(IllegalStateException.class, () -> {
            try (JeiRenderScope scope = new JeiRenderScope()) {
                assertTrue(JeiRenderScope.capture("75%", 5, 12, matrix));
                assertTrue(JeiRenderScope.capture(FormattedCharSequence.forward("20%", Style.EMPTY), 0, 0, matrix));
                assertFalse(JeiRenderScope.capture("Energy: 75 FE", 5, 12, matrix));
                assertEquals(2, scope.labels().size());
                assertEquals(14, scope.labels().get(0).x());
                assertEquals(32, scope.labels().get(0).y());
                throw new IllegalStateException("category failed");
            }
        });
        assertFalse(JeiRenderScope.active());
    }

    @Test
    void refusesPngWhenTheEncodedImageIsMissingItsEndChunk(@TempDir Path temporary) throws IOException {
        Path image = temporary.resolve("fixture.png");
        assertTrue(ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "PNG", image.toFile()));
        OffscreenRenderer.requireCompletePng(image);
        byte[] complete = Files.readAllBytes(image);
        Files.write(image, Arrays.copyOf(complete, complete.length - 1));

        assertThrows(IOException.class, () -> OffscreenRenderer.requireCompletePng(image));
    }

    @Test
    void endChunkBytesInsideTruncatedImageDataDoNotCompleteThePng(@TempDir Path temporary) throws IOException {
        Path image = temporary.resolve("fixture.png");
        assertTrue(ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB), "PNG", image.toFile()));
        byte[] complete = Files.readAllBytes(image);
        ByteBuffer chunks = ByteBuffer.wrap(complete);
        int firstDataChunk = 8 + 12 + chunks.getInt(8);
        assertEquals(0x49444154, chunks.getInt(firstDataChunk + 4));

        chunks.putInt(firstDataChunk, chunks.getInt(firstDataChunk) + 12);
        Files.write(image, complete);

        assertThrows(IOException.class, () -> OffscreenRenderer.requireCompletePng(image));
    }
}
