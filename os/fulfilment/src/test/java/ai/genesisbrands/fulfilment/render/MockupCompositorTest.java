package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class MockupCompositorTest {

    @Test
    void containFitsInsideAndCoverFillsTheArea() {
        MockupCompositor.Area a = new MockupCompositor.Area(10, 20, 200, 100);
        assertThat(MockupCompositor.place(100, 100, a, "contain")).containsExactly(60, 20, 100, 100);
        assertThat(MockupCompositor.place(100, 100, a, "cover")).containsExactly(10, -30, 200, 200);
    }

    @Test
    void theDesignLandsOnlyInThePrintArea() throws Exception {
        byte[] base = png(100, 100, Color.WHITE);
        byte[] design = png(10, 10, Color.RED);
        byte[] out = MockupCompositor.composite(base, design, new MockupCompositor.Area(25, 25, 50, 50),
            MockupCompositor.Transform.DEFAULT);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(out));
        assertThat(img.getWidth()).isEqualTo(100);
        assertThat(new Color(img.getRGB(50, 50))).isEqualTo(Color.RED);
        assertThat(new Color(img.getRGB(5, 5))).isEqualTo(Color.WHITE);
        assertThat(new Color(img.getRGB(90, 50))).isEqualTo(Color.WHITE);
    }

    @Test
    void multiplyKeepsTheShadowsOfTheBase() throws Exception {
        byte[] base = png(40, 40, new Color(128, 128, 128));
        byte[] design = png(40, 40, Color.WHITE);
        byte[] out = MockupCompositor.composite(base, design, new MockupCompositor.Area(0, 0, 40, 40),
            new MockupCompositor.Transform("contain", 0, 1, "multiply"));
        Color c = new Color(ImageIO.read(new ByteArrayInputStream(out)).getRGB(20, 20));
        assertThat(c.getRed()).isBetween(126, 130); // white × grey = grey
    }

    private static byte[] png(int w, int h, Color c) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
