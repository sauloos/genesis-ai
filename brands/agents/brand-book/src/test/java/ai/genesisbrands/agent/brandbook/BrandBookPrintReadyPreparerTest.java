package ai.genesisbrands.agent.brandbook;

import ai.genesisbrands.platform.print.CoverDimensions;
import ai.genesisbrands.platform.print.PrintReadyPreparer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BrandBookPrintReadyPreparerTest {

    private static final float PT = 72f / 25.4f;
    private final BrandBookPrintReadyPreparer preparer = new BrandBookPrintReadyPreparer();

    @Test
    void handlesOnlyTheBrandBook() {
        assertThat(preparer.handles("brand-book")).isTrue();
        assertThat(preparer.handles("document")).isFalse();
        assertThat(preparer.handles(null)).isFalse();
    }

    @Test
    void theFirstAndLastPagesBecomeTheCoverAndTheRestTheInsidePaddedToTheStep() throws Exception {
        byte[] pdf = book(PDRectangle.A4, 12, new Color(20, 40, 160));
        AtomicInteger askedFor = new AtomicInteger();
        PrintReadyPreparer.Prepared out = preparer.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> {
                askedFor.set(pages);
                return new CoverDimensions(470, 316, 10, 15);
            }));

        assertThat(out.pageCount()).isEqualTo(24);
        assertThat(askedFor.get()).isEqualTo(24);
        try (PDDocument inside = PDDocument.load(out.files().get(PrintReadyPreparer.INSIDE))) {
            assertThat(inside.getNumberOfPages()).isEqualTo(24);
            PDRectangle box = inside.getPage(0).getMediaBox();
            assertThat(box.getWidth()).isCloseTo(216 * PT, org.assertj.core.data.Offset.offset(0.5f));
            assertThat(box.getHeight()).isCloseTo(286 * PT, org.assertj.core.data.Offset.offset(0.5f));
        }
        try (PDDocument cover = PDDocument.load(out.files().get(PrintReadyPreparer.COVER))) {
            assertThat(cover.getNumberOfPages()).isEqualTo(1);
            PDRectangle box = cover.getPage(0).getMediaBox();
            assertThat(box.getWidth()).isCloseTo(470 * PT, org.assertj.core.data.Offset.offset(0.5f));
            assertThat(box.getHeight()).isCloseTo(316 * PT, org.assertj.core.data.Offset.offset(0.5f));
        }
    }

    @Test
    void anOddInsideCountIsRoundedUpToThePageStep() throws Exception {
        byte[] pdf = book(PDRectangle.A4, 29, Color.WHITE);
        PrintReadyPreparer.Prepared out = preparer.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 297, 3, 24, 200, 4, pages -> new CoverDimensions(470, 330, 12, 15)));
        assertThat(out.pageCount()).isEqualTo(28);
    }

    @Test
    void theSpineTakesTheColourOfTheFrontCoversEdge() throws Exception {
        try (PDDocument doc = PDDocument.load(book(PDRectangle.A4, 4, new Color(200, 30, 30)))) {
            Color c = BrandBookPrintReadyPreparer.spineColour(doc);
            assertThat(c.getRed()).isGreaterThan(150);
            assertThat(c.getGreen()).isLessThan(80);
        }
    }

    @Test
    void refusesALandscapeBookOnAPortraitProduct() throws Exception {
        byte[] pdf = book(new PDRectangle(PDRectangle.A4.getHeight(), PDRectangle.A4.getWidth()), 10, Color.WHITE);
        assertThatThrownBy(() -> preparer.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> new CoverDimensions(470, 316, 10, 15))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("landscape");
    }

    @Test
    void refusesMoreInsidePagesThanTheProductTakes() throws Exception {
        byte[] pdf = book(PDRectangle.A4, 30, Color.WHITE);
        assertThatThrownBy(() -> preparer.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 20, 2, pages -> new CoverDimensions(470, 316, 10, 15))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("at most 20");
    }

    @Test
    void refusesABookTooShortToBind() throws Exception {
        byte[] pdf = book(PDRectangle.A4, 2, Color.WHITE);
        assertThatThrownBy(() -> preparer.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> new CoverDimensions(470, 316, 10, 15))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too short");
    }

    /** A PDF of {@code pages} pages; the first is filled with {@code coverColour}. */
    private static byte[] book(PDRectangle size, int pages, Color coverColour) throws Exception {
        try (PDDocument doc = new PDDocument()) {
            for (int i = 0; i < pages; i++) {
                PDPage p = new PDPage(size);
                doc.addPage(p);
                try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                    cs.setNonStrokingColor(i == 0 ? coverColour : Color.LIGHT_GRAY);
                    cs.addRect(0, 0, size.getWidth(), size.getHeight());
                    cs.fill();
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
