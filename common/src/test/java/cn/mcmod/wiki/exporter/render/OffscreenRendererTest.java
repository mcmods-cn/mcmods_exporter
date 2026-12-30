package cn.mcmod.wiki.exporter.render;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import static org.junit.jupiter.api.Assertions.*;

class OffscreenRendererTest {
    @Test void retriesClippedSilhouettesAndCentersVisiblePixels() {
        BufferedImage frame = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        org.junit.jupiter.api.Assertions.assertNull(OffscreenRenderer.fitEntity(frame, 32));
        frame.setRGB(0, 14, 0xffffffff);
        org.junit.jupiter.api.Assertions.assertNull(OffscreenRenderer.fitEntity(frame, 32));
        frame.setRGB(0, 14, 0);
        frame.setRGB(7, 12, 0xffffffff);
        BufferedImage fitted = OffscreenRenderer.fitEntity(frame, 128);
        assertEquals(0xffffffff, fitted.getRGB(64,64));
        assertEquals(0, fitted.getRGB(0,0));
    }

    @Test void preservesTransparentRgbaAndFlipsExactlyOnce(@TempDir Path root) throws Exception {
        ByteBuffer pixels = ByteBuffer.wrap(new byte[] {1,2,3,0, 4,5,6,127, 7,8,9,-1, 10,11,12,-128});
        BufferedImage flipped = OffscreenRenderer.flip(pixels, 2, 2);
        assertEquals(0xff070809, flipped.getRGB(0,0));
        assertEquals(0x00010203, flipped.getRGB(0,1));
        assertEquals(0x800a0b0c, flipped.getRGB(1,0));
        for (int size : new int[]{32,128,256}) {
            Path path = root.resolve(size + ".png");
            BufferedImage image = new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
            image.setRGB(1, 2, flipped.getRGB(1,1));
            OffscreenRenderer.write(image, path);
            BufferedImage result = ImageIO.read(path.toFile());
            assertEquals(size, result.getWidth());
            assertEquals(size, result.getHeight());
            assertEquals(0x7f040506, result.getRGB(1,2));
            assertEquals(0, result.getRGB(0,0));
        }
    }
}
