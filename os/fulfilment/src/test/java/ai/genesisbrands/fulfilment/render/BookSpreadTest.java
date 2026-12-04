package ai.genesisbrands.fulfilment.render;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class BookSpreadTest {

    /** A PDF of A4 pages; the pages whose index is in {@code painted} get a coloured block. */
    private static byte[] pdf(int pages, PDRectangle size, int... painted) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage(size);
                doc.addPage(page);
                for (int p : painted) {
                    if (p != i) continue;
                    try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                        cs.setNonStrokingColor(new Color(20, 60, 140));
                        cs.addRect(40, 40, size.getWidth() / 2, size.getHeight() / 2);
                        cs.fill();
                    }
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void picksTheInsideSpreadWithTheMostOnIt() throws Exception {
        // Page 1 is the cover; pages 2-3 are blank, pages 4-5 carry content.
        BufferedImage s = BookSpread.of(pdf(7, PDRectangle.A4, 0, 3, 4)).orElseThrow();
        // Two portrait pages side by side make a landscape spread.
        assertThat(s.getWidth()).isGreaterThan(s.getHeight());
        int quarter = s.getWidth() / 4;
        // The block sits at the bottom left of each page: dark there, white at the top right.
        assertThat(blue(s.getRGB(quarter / 2, s.getHeight() - 150))).isTrue();
        assertThat(blue(s.getRGB(2 * quarter + quarter / 2, s.getHeight() - 150))).isTrue();
        assertThat(s.getRGB(quarter + quarter / 2, 30) & 0xffffff).isEqualTo(0xffffff);
    }

    @Test
    void landscapePagesMakeAWideSpread() throws Exception {
        PDRectangle landscape = new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth());
        BufferedImage s = BookSpread.of(pdf(4, landscape, 1, 2)).orElseThrow();
        assertThat(s.getWidth() / (double) s.getHeight()).isBetween(2.7, 3.1);
    }

    @Test
    void aPdfWithoutInsidePagesHasNoSpread() throws Exception {
        assertThat(BookSpread.of(pdf(2, PDRectangle.A4))).isEmpty();
    }

    @Test
    void theGutterIsShaded() {
        BufferedImage white = new BufferedImage(100, 140, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = white.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 100, 140);
        g.dispose();
        BufferedImage s = BookSpread.join(white, white);
        assertThat(s.getRGB(99, 70) & 0xff).isLessThan(s.getRGB(20, 70) & 0xff);
    }

    private static boolean blue(int rgb) {
        int r = (rgb >> 16) & 0xff;
        int b = rgb & 0xff;
        return b > 100 && r < 80;
    }
}
