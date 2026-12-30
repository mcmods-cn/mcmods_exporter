package cn.mcmod.wiki.exporter.render;

import com.mojang.blaze3d.platform.NativeImage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OffscreenRendererTest {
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

    @Test
    void publishesCompleteNativeImageWithAlpha(@TempDir Path temporary) throws IOException {
        Path file = temporary.resolve("example.png");
        try (NativeImage image = new NativeImage(4, 4, true)) {
            // 1.21.4 setPixel takes ARGB, matching BufferedImage.getRGB.
            image.setPixel(1, 2, 0x80996633);
            OffscreenRenderer.writePng(image, file);
        }
        OffscreenRenderer.requireCompletePng(file);
        BufferedImage output = ImageIO.read(file.toFile());
        assertEquals(0x80996633, output.getRGB(1, 2));
        assertEquals(0, output.getRGB(0, 0));
    }

    @Test
    void detectsFullyTransparentAndVisibleCaptures() {
        try (NativeImage image = new NativeImage(4, 4, true)) {
            image.fillRect(0, 0, 4, 4, 0x00000000);
            assertFalse(OffscreenRenderer.hasVisiblePixels(image));

            image.setPixel(2, 1, 0xFF336699);
            assertTrue(OffscreenRenderer.hasVisiblePixels(image));
        }
    }
}
