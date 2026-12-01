package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EmbroideryLookTest {

    /** White background, a big red disc, a blue bar and a 1 px hairline. */
    private static BufferedImage design() {
        BufferedImage img = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 400, 200);
        g.setColor(Color.RED);
        g.fillOval(20, 20, 160, 160);
        g.setColor(Color.BLUE);
        g.fillRect(220, 80, 160, 40);
        g.setColor(Color.BLACK);
        g.drawLine(220, 20, 380, 20);
        g.dispose();
        return img;
    }

    @Test
    void dropsTheBackgroundAndHairlines() {
        BufferedImage out = EmbroideryLook.apply(design(), 6);
        assertEquals(0, out.getRGB(5, 5) >>> 24, "background is gone");
        assertEquals(255, out.getRGB(100, 100) >>> 24, "the disc is stitched");
        assertTrue(out.getRGB(300, 20) >>> 24 < 255, "a 1 px line is too fine to stitch");
    }

    @Test
    void keepsAtMostTheThreadCount() {
        BufferedImage img = new BufferedImage(300, 100, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        for (int i = 0; i < 6; i++) {
            g.setColor(Color.getHSBColor(i / 6f, 1f, 1f));
            g.fillRect(i * 50, 0, 50, 100);
        }
        g.dispose();
        int[] px = img.getRGB(0, 0, 300, 100, null, 0, 300);
        boolean[] on = EmbroideryLook.coverage(px, 300, 100);
        assertTrue(EmbroideryLook.palette(px, on, 3).length <= 3);
        assertEquals(6, EmbroideryLook.palette(px, on, 12).length, "no more threads than the design has colours");
    }

    @Test
    void stitchesHaveTexture() {
        BufferedImage out = EmbroideryLook.apply(design(), 6);
        Set<Integer> shades = new HashSet<>();
        int min = 255, max = 0;
        for (int y = 80; y < 120; y++) {
            for (int x = 80; x < 120; x++) {
                int red = (out.getRGB(x, y) >> 16) & 255;
                shades.add(out.getRGB(x, y) & 0xFFFFFF);
                min = Math.min(min, red);
                max = Math.max(max, red);
            }
        }
        assertTrue(shades.size() >= 3, "satin ridges vary the shade");
        assertTrue(max - min > 40, "ridges and grooves differ visibly");
    }

    @Test
    void readsTheDecorationFromTheSpec() {
        assertFalse(Decoration.of(null).embroidery());
        assertFalse(Decoration.of("{\"trim\":{\"w\":1,\"h\":1}}").embroidery());
        Decoration d = Decoration.of("{\"decoration\":\"embroidery\",\"threads\":4}");
        assertTrue(d.embroidery());
        assertEquals(4, d.threads());
        assertEquals(EmbroideryLook.DEFAULT_THREADS, Decoration.of("{\"decoration\":\"embroidery\",\"threads\":40}").threads());
        assertEquals("", Decoration.PRINT.cacheTag());
    }
}
