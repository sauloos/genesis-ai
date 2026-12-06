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
    private final BrandBookPrintReadyPreparer preparer = new BrandBookPrintReadyPreparer(f -> null);

    /** Gelato's 210x280 hardcover at 30 pages: wrap 17, faces 208x286 inset 20, hinges 8, spine 6. */
    private static final CoverDimensions HARDCOVER = new CoverDimensions(478, 326, 6, 17, 8, 20);

    @Test
    void eachCoverFillsItsFaceAndRunsOnOverTheWrapAndHinge() throws Exception {
        byte[] pdf = twoCovers(new Color(200, 30, 30), new Color(20, 120, 40), null);
        PrintReadyPreparer.Prepared out = preparer.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> HARDCOVER));
        try (PDDocument cover = PDDocument.load(out.files().get(PrintReadyPreparer.COVER))) {
            java.awt.image.BufferedImage img = new org.apache.pdfbox.rendering.PDFRenderer(cover).renderImageWithDPI(0, 25.4f);
            // 1 px per mm. Front face (x 250..458): its red edge band runs into the hinge and outer wrap.
            assertRed(img.getRGB(300, 150));
            assertRed(img.getRGB(245, 150)); // front hinge
            assertRed(img.getRGB(470, 150)); // outer wrap
            assertRed(img.getRGB(475, 3));   // top-right corner
            // Back face (x 20..228) is green, wraps and hinge included.
            assertGreen(img.getRGB(100, 150));
            assertGreen(img.getRGB(5, 320));
            assertGreen(img.getRGB(232, 150));
            // The face's inner marker sits right at the face's top-left corner, not cut off by the wrap.
            Color marker = new Color(img.getRGB(252, 22));
            assertThat(marker.getBlue()).isGreaterThan(150);
        }
    }

    @Test
    void aWideSpineCarriesTheBrandName() throws Exception {
        byte[] ttf;
        try (java.io.InputStream in = PDDocument.class.getResourceAsStream("/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            ttf = in.readAllBytes();
        }
        byte[] pdf = twoCovers(new Color(20, 20, 90), Color.WHITE, "Northwind Brand Identity Guidelines");
        java.util.List<String> asked = new java.util.ArrayList<>();
        BrandBookPrintReadyPreparer withFonts = new BrandBookPrintReadyPreparer(f -> {
            asked.add(f);
            return ttf;
        });
        PrintReadyPreparer.Prepared out = withFonts.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> HARDCOVER));
        try (PDDocument cover = PDDocument.load(out.files().get(PrintReadyPreparer.COVER))) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(cover);
            assertThat(text.replaceAll("\\s", "")).contains("Northwind").doesNotContain("Guidelines");
        }
        assertThat(asked).isNotEmpty();
        // A narrow spine gets colour only.
        PrintReadyPreparer.Prepared thin = withFonts.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> new CoverDimensions(428.88, 286, 2.88, 3)));
        try (PDDocument cover = PDDocument.load(thin.files().get(PrintReadyPreparer.COVER))) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(cover).trim()).isEmpty();
        }
    }

    @Test
    void aDesignedSpineIsDrawnAtTheBooksSpineWidth() throws Exception {
        byte[] ttf;
        try (java.io.InputStream in = PDDocument.class.getResourceAsStream("/org/apache/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
            ttf = in.readAllBytes();
        }
        java.awt.image.BufferedImage mark = new java.awt.image.BufferedImage(40, 40, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = mark.createGraphics();
        g.setColor(new Color(240, 0, 240));
        g.fillRect(0, 0, 40, 40);
        g.dispose();
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(mark, "png", png);
        // Ink too close to the background: the cover file swaps it for one that reads.
        ai.genesisbrands.platform.print.SpineDesign design = new ai.genesisbrands.platform.print.SpineDesign(
            "#14325a", "#1a3a66", "#c8a040", "Northwind", "Liberation Sans", true, 0.1, png.toByteArray(),
            "Brand book 2026", null, true);
        byte[] pdf = twoCovers(new Color(200, 30, 30), new Color(20, 120, 40), "Northwind Brand Identity Guidelines");
        BrandBookPrintReadyPreparer withFonts = new BrandBookPrintReadyPreparer(f -> ttf);
        // A 12 mm spine: back face 20..228, hinge 228..236, spine 236..248, hinge 248..256, front 256..464.
        CoverDimensions thick = new CoverDimensions(484, 326, 12, 17, 8, 20);
        PrintReadyPreparer.Prepared out = withFonts.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> thick, design));
        try (PDDocument cover = PDDocument.load(out.files().get(PrintReadyPreparer.COVER))) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(cover).replaceAll("\\s", "");
            assertThat(text).contains("NORTHWIND").contains("Brandbook2026");
            java.awt.image.BufferedImage img = new org.apache.pdfbox.rendering.PDFRenderer(cover).renderImageWithDPI(0, 25.4f * 4);
            // 4 px per mm. The spine's own colour near its fold, away from the text.
            Color bg = new Color(img.getRGB(237 * 4, 160 * 4));
            assertThat(bg.getBlue()).as("spine at %s", bg).isBetween(70, 110);
            assertThat(bg.getRed()).as("spine at %s", bg).isLessThan(40);
            // The mark sits at the head, below the 10 mm margin inside the face.
            Color head = new Color(img.getRGB(242 * 4, 34 * 4));
            assertThat(head.getRed()).as("mark at %s", head).isGreaterThan(200);
            assertThat(head.getGreen()).as("mark at %s", head).isLessThan(60);
            // The covers keep their own colours either side.
            assertRed(img.getRGB(300 * 4, 150 * 4));
            assertGreen(img.getRGB(100 * 4, 150 * 4));
        }
        // A thin softcover spine carries the colour only.
        PrintReadyPreparer.Prepared thin = withFonts.prepare(new PrintReadyPreparer.Request("brand-book", pdf,
            210, 280, 3, 24, 200, 2, pages -> new CoverDimensions(428.88, 286, 2.88, 3), design));
        try (PDDocument cover = PDDocument.load(thin.files().get(PrintReadyPreparer.COVER))) {
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(cover).trim()).isEmpty();
        }
    }

    @Test
    void spineInkIsSwappedWhenItWouldNotRead() {
        Color navy = new Color(20, 50, 90);
        assertThat(BrandBookPrintReadyPreparer.readable(new Color(30, 60, 100), navy)).isEqualTo(Color.WHITE);
        assertThat(BrandBookPrintReadyPreparer.readable(new Color(250, 240, 200), navy)).isEqualTo(new Color(250, 240, 200));
        assertThat(BrandBookPrintReadyPreparer.readable(Color.WHITE, new Color(250, 250, 245)).getRed()).isLessThan(40);
        assertThat(BrandBookPrintReadyPreparer.hex("#C8A040", Color.BLACK)).isEqualTo(new Color(200, 160, 64));
        assertThat(BrandBookPrintReadyPreparer.hex("teal", Color.BLACK)).isEqualTo(Color.BLACK);
    }

    @Test
    void fontFamiliesAreReadFromPdfFontNames() {
        assertThat(SpineFonts.familyOf("ABCDEF+PlayfairDisplay-Bold")).isEqualTo("Playfair Display");
        assertThat(SpineFonts.familyOf("Fraunces_144pt-SemiBold")).isEqualTo("Fraunces");
        assertThat(SpineFonts.familyOf("XYZABC+DMSans-Regular")).isEqualTo("DM Sans");
        assertThat(SpineFonts.familyOf(null)).isNull();
    }

    private static void assertRed(int rgb) {
        Color c = new Color(rgb);
        assertThat(c.getRed()).as("red at %s", c).isGreaterThan(150);
        assertThat(c.getGreen()).as("red at %s", c).isLessThan(80);
    }

    private static void assertGreen(int rgb) {
        Color c = new Color(rgb);
        assertThat(c.getGreen()).as("green at %s", c).isGreaterThan(90);
        assertThat(c.getRed()).as("green at %s", c).isLessThan(60);
    }

    /** A 210x280 mm book: the front cover in {@code front} with a blue square in its top-left corner, the back in {@code back}. */
    private static byte[] twoCovers(Color front, Color back, String title) throws Exception {
        PDRectangle size = new PDRectangle(210 * PT, 280 * PT);
        try (PDDocument doc = new PDDocument()) {
            for (int i = 0; i < 6; i++) {
                PDPage p = new PDPage(size);
                doc.addPage(p);
                try (PDPageContentStream cs = new PDPageContentStream(doc, p)) {
                    cs.setNonStrokingColor(i == 0 ? front : i == 5 ? back : Color.LIGHT_GRAY);
                    cs.addRect(0, 0, size.getWidth(), size.getHeight());
                    cs.fill();
                    if (i == 0) {
                        cs.setNonStrokingColor(new Color(20, 20, 230));
                        cs.addRect(0, size.getHeight() - 6 * PT, 6 * PT, 6 * PT);
                        cs.fill();
                    }
                }
            }
            if (title != null) doc.getDocumentInformation().setTitle(title);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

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
