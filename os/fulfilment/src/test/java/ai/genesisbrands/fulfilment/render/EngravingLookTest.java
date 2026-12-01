package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class EngravingLookTest {

    /** White background, a red disc and a blue bar: two colours that engrave as one tone. */
    private static BufferedImage design() {
        BufferedImage img = new BufferedImage(400, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 400, 200);
        g.setColor(Color.RED);
        g.fillOval(20, 20, 160, 160);
        g.setColor(Color.BLUE);
        g.fillRect(220, 80, 160, 40);
        g.dispose();
        return img;
    }

    @Test
    void everyMarkIsTheToneAndTheBackgroundIsGone() {
        int tone = EngravingLook.tone("#c8a253");
        BufferedImage out = EngravingLook.apply(design(), tone);
        int sx = out.getWidth() / 400;
        assertEquals(0, out.getRGB(5 * sx, 5 * sx) >>> 24, "background is gone");
        for (int[] p : new int[][]{{100, 100}, {300, 100}}) {
            int c = out.getRGB(p[0] * sx, p[1] * sx);
            assertEquals(255, c >>> 24);
            int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
            // brass: red > green > blue, whatever colour the design had
            assertTrue(r > g && g > b, "engraved in the tone at " + p[0]);
        }
    }

    @Test
    void readsTheDecorationFromTheSpec() {
        Decoration d = Decoration.of("{\"decoration\":\"engraving\",\"engraveTone\":\"#D9D9D9\"}");
        assertTrue(d.engraving());
        assertFalse(d.embroidery());
        assertEquals("#d9d9d9", d.tone());
        assertEquals("-engd9d9d9", d.cacheTag());
        assertEquals(EngravingLook.DEFAULT_TONE, Decoration.of("{\"decoration\":\"engraving\",\"engraveTone\":\"gold\"}").tone());
        assertEquals(0xc8a253, EngravingLook.tone(null));
    }
}
