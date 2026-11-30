package cn.mcmod.wiki.exporter.render;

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
}
