package ai.genesisbrands.fulfilment.render;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BookPagesTest {

    /** A PDF of A5 pages; the last page is painted a solid colour so the back cover can be told apart. */
    private static byte[] pdf(int pages) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage(PDRectangle.A5);
                doc.addPage(page);
                if (i == pages - 1) {
                    try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                        cs.setNonStrokingColor(new Color(20, 60, 140));
                        cs.addRect(0, 0, PDRectangle.A5.getWidth(), PDRectangle.A5.getHeight());
                        cs.fill();
                    }
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void countsAndDrawsEachPage() throws Exception {
        byte[] book = pdf(6);
        assertThat(BookPages.count(book)).isEqualTo(6);
        BufferedImage first = BookPages.page(book, 0, 36).orElseThrow();
        assertThat(first.getHeight()).isGreaterThan(first.getWidth());          // A5 portrait
        assertThat(new Color(first.getRGB(first.getWidth() / 2, first.getHeight() / 2))).isEqualTo(Color.WHITE);
        assertThat(BookPages.page(book, 6, 36)).isEmpty();
        assertThat(BookPages.page(book, -1, 36)).isEmpty();
    }

    @Test
    void theBackCoverIsTheLastPage() throws Exception {
        BufferedImage back = BookPages.back(pdf(4)).orElseThrow();
        Color mid = new Color(back.getRGB(back.getWidth() / 2, back.getHeight() / 2));
        assertThat(mid.getBlue()).isGreaterThan(100);
        assertThat(mid.getRed()).isLessThan(60);
        // a single sheet has no back
        assertThat(BookPages.back(pdf(1))).isEmpty();
    }

    @Test
    void theBackModeIsReadFromTheTransform() {
        assertThat(MockupCompositor.transform(Map.of("mode", "back")).back()).isTrue();
        assertThat(MockupCompositor.transform(Map.of("mode", "BACK")).back()).isTrue();
        assertThat(MockupCompositor.transform(Map.of("mode", "spread")).back()).isFalse();
        assertThat(MockupCompositor.transform(Map.of()).back()).isFalse();
    }
}
