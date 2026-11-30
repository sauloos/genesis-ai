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

    @Test
    void aPerspectiveAreaWarpsTheDesignIntoTheQuad() throws Exception {
        byte[] base = png(200, 200, Color.WHITE);
        byte[] design = png(50, 50, Color.BLUE);
        // A trapezoid: narrow at the top, wide at the bottom.
        MockupCompositor.Area a = MockupCompositor.Area.from(java.util.Map.of("corners",
            java.util.List.of(java.util.List.of(80, 40), java.util.List.of(120, 40),
                java.util.List.of(160, 160), java.util.List.of(40, 160))));
        assertThat(a.quad()).isTrue();
        assertThat(a.x()).isEqualTo(40);
        assertThat(a.w()).isEqualTo(120);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(
            MockupCompositor.composite(base, design, a, new MockupCompositor.Transform("cover", 0, 1, "normal"))));
        assertThat(new Color(img.getRGB(100, 100))).isEqualTo(Color.BLUE);   // inside
        assertThat(new Color(img.getRGB(50, 150))).isEqualTo(Color.BLUE);    // wide bottom
        assertThat(new Color(img.getRGB(50, 50))).isEqualTo(Color.WHITE);    // outside the narrow top
        assertThat(new Color(img.getRGB(100, 190))).isEqualTo(Color.WHITE);  // below
    }

    @Test
    void aCurvedAreaBowsTheDesignAlongItsBentEdges() throws Exception {
        byte[] base = png(200, 200, Color.WHITE);
        byte[] design = png(50, 50, Color.BLUE);
        var corners = java.util.List.of(java.util.List.of(40, 60), java.util.List.of(160, 60),
            java.util.List.of(160, 160), java.util.List.of(40, 160));
        // The top edge bows up through (100, 30); the others stay straight (bend = their midpoint).
        var bends = java.util.List.of(java.util.List.of(100, 30), java.util.List.of(160, 110),
            java.util.List.of(100, 160), java.util.List.of(40, 110));
        MockupCompositor.Area a = MockupCompositor.Area.from(java.util.Map.of("corners", corners, "bends", bends));
        assertThat(a.curved()).isTrue();
        assertThat(a.y()).isCloseTo(30, org.assertj.core.data.Offset.offset(1.0)); // the box includes the bulge
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(
            MockupCompositor.composite(base, design, a, new MockupCompositor.Transform("cover", 0, 1, "normal"))));
        assertThat(new Color(img.getRGB(100, 40))).isEqualTo(Color.BLUE);   // inside the bulge, above the straight edge
        assertThat(new Color(img.getRGB(45, 50))).isEqualTo(Color.WHITE);   // the bulge is zero at the corners
        assertThat(new Color(img.getRGB(100, 120))).isEqualTo(Color.BLUE);
        assertThat(new Color(img.getRGB(100, 175))).isEqualTo(Color.WHITE);
    }

    @Test
    void straightBendsAreTheSameAsPerspective() {
        double[] c = {80, 40, 120, 40, 160, 160, 40, 160};
        MockupCompositor.Surface flat = new MockupCompositor.Surface(c, null);
        double[] mids = new double[8];
        double[][] at = {{0.5, 0}, {1, 0.5}, {0.5, 1}, {0, 0.5}};
        for (int i = 0; i < 4; i++) {
            double[] m = flat.at(at[i][0], at[i][1]);
            mids[i * 2] = m[0];
            mids[i * 2 + 1] = m[1];
        }
        MockupCompositor.Surface bent = new MockupCompositor.Surface(c, mids);
        for (double u = 0; u <= 1; u += 0.25) {
            for (double v = 0; v <= 1; v += 0.25) {
                assertThat(bent.at(u, v)).containsExactly(flat.at(u, v), org.assertj.core.data.Offset.offset(1e-9));
            }
        }
        double[] uv = bent.uv(100, 100, null);
        assertThat(bent.at(uv[0], uv[1])).containsExactly(new double[]{100, 100}, org.assertj.core.data.Offset.offset(0.01));
    }

    @Test
    void aPlainAreaReadsFromJson() {
        MockupCompositor.Area a = MockupCompositor.Area.from(java.util.Map.of("x", 5, "y", 6, "w", 70, "h", 80));
        assertThat(a.quad()).isFalse();
        assertThat(new double[]{a.x(), a.y(), a.w(), a.h()}).containsExactly(5, 6, 70, 80);
    }

    @Test
    void jpegEncodingFlattensOntoWhite() throws Exception {
        BufferedImage clear = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        BufferedImage back = ImageIO.read(new ByteArrayInputStream(MockupCompositor.encode(clear, "jpg")));
        assertThat(new Color(back.getRGB(5, 5)).getRed()).isGreaterThan(250);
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
