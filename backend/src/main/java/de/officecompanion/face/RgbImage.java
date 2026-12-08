package de.officecompanion.face;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/**
 * Bild als gepackte RGB-Pixel (0xRRGGBB) – nur im Arbeitsspeicher, wird nie gespeichert.
 */
public record RgbImage(int width, int height, int[] pixels) {

    public static RgbImage decodeJpeg(byte[] jpeg) throws IOException {
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(jpeg));
        if (img == null) {
            throw new IOException("Bild konnte nicht gelesen werden");
        }
        return of(img);
    }

    public static RgbImage of(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        return new RgbImage(w, h, img.getRGB(0, 0, w, h, null, 0, w));
    }

    /** Bilinear interpolierter Kanalwert (0..255) an einer Subpixel-Position; außerhalb schwarz. */
    public float sample(float x, float y, int shift) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        float fx = x - x0;
        float fy = y - y0;
        float c00 = channel(x0, y0, shift);
        float c10 = channel(x0 + 1, y0, shift);
        float c01 = channel(x0, y0 + 1, shift);
        float c11 = channel(x0 + 1, y0 + 1, shift);
        return (c00 * (1 - fx) + c10 * fx) * (1 - fy) + (c01 * (1 - fx) + c11 * fx) * fy;
    }

    private float channel(int x, int y, int shift) {
        if (x < 0 || y < 0 || x >= width || y >= height) {
            return 0;
        }
        return (pixels[y * width + x] >> shift) & 0xFF;
    }
}
