package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.fulfilment.render.MockupCompositor;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BookSpineCompositeTest {

    @Test
    void theSpineStripIsReadFromThePrintAreaOnlyWithFourCorners() {
        Map<String, Object> area = Map.of("x", 10, "y", 10, "w", 50, "h", 80,
            "spine", Map.of("corners", List.of(List.of(2, 10), List.of(10, 10), List.of(10, 90), List.of(2, 90))));
        MockupCompositor.Area s = ProductPhotoService.spineArea(area);
        assertThat(s).isNotNull();
        assertThat(s.quad()).isTrue();
        assertThat(s.x()).isEqualTo(2);
        assertThat(s.w()).isEqualTo(8);

        assertThat(ProductPhotoService.spineArea(Map.of("x", 1))).isNull();
        assertThat(ProductPhotoService.spineArea(Map.of("spine", Map.of("corners", List.of(List.of(1, 2)))))).isNull();
    }

    @Test
    void theSpineArtIsStretchedOverTheStripCornerToCorner() {
        BufferedImage photo = solid(100, 100, Color.WHITE);
        BufferedImage spine = new BufferedImage(20, 50, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = spine.createGraphics();
        g.setColor(Color.BLUE);
        g.fillRect(0, 0, 10, 50);
        g.setColor(Color.RED);
        g.fillRect(10, 0, 10, 50);
        g.dispose();
        MockupCompositor.Area strip = new MockupCompositor.Area(20, 10, 20, 80,
            new double[]{20, 10, 40, 10, 40, 90, 20, 90});

        BufferedImage out = ProductPhotoService.withSpine(photo, strip, spine, MockupCompositor.Transform.DEFAULT);

        assertThat(new Color(out.getRGB(24, 50)).getBlue()).isGreaterThan(200);
        assertThat(new Color(out.getRGB(36, 50)).getRed()).isGreaterThan(200);
        assertThat(new Color(out.getRGB(36, 50)).getBlue()).isLessThan(60);
        assertThat(out.getRGB(60, 50)).isEqualTo(Color.WHITE.getRGB());
        assertThat(ProductPhotoService.withSpine(photo, null, spine, null)).isSameAs(photo);
    }

    private static BufferedImage solid(int w, int h, Color c) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }
}
