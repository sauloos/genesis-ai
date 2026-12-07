package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.PrintTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The letterhead as a Word template, header and footer pictures and a print PDF with a blank middle. */
class LetterheadOfficeFilesTest {

    private static final Path SAMPLES = Path.of(System.getProperty("letterhead.samples",
        "/private/tmp/claude-501/-Users-saulo-genesis-ai/b072afd5-722d-4778-aaac-90c3453fde80/scratchpad/letterhead-samples"));

    /** Real details mixed with the stand-ins a model writes when the brief has none. */
    private static Map<String, Object> content() {
        Map<String, Object> contact = new LinkedHashMap<>();
        contact.put("address", "14 Quay Street, Bristol BS1 4AA");
        contact.put("phone", "+44 117 496 0123");
        contact.put("email", "hello@harbourpine.co.uk");
        contact.put("web", "harbourpine.co.uk");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("variant", "plain");
        m.put("contact", contact);
        return m;
    }

    private static byte[] logoPng() throws Exception {
        BufferedImage img = new BufferedImage(240, 120, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0x1f5c4a));
        g.fillOval(0, 0, 120, 120);
        g.setColor(new Color(0xf2c14e));
        g.fillRect(140, 40, 100, 40);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static DocxWriter writer() {
        return new DocxWriter(List.of(new LetterheadDocx()));
    }

    private static Map<String, String> unzip(byte[] zip) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                out.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
        }
        return out;
    }

    private static String part(Map<String, String> parts, String prefix) {
        return parts.entrySet().stream().filter(e -> e.getKey().startsWith("word/" + prefix) && e.getKey().endsWith(".xml"))
            .map(e -> new String(e.getValue().getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8)).findFirst().orElse("");
    }

    @Test
    void theWordTemplateCarriesTheBrandInItsHeaderAndFooterAndLeavesTheBodyEmpty() throws Exception {
        BrandTokens brand = BrandTokens.sampleBrand();
        byte[] docx = writer().write("letterhead", brand, LayoutContent.from(content()), logoPng(), 2.0);
        Map<String, String> parts = unzip(docx);

        String header = part(parts, "header");
        assertThat(header).contains("Harbour &amp; Pine").contains("<w:drawing>").contains("Slow-roasted coffee, by the water");
        assertThat(parts.keySet()).anyMatch(k -> k.startsWith("word/media/"));

        String footer = part(parts, "footer");
        assertThat(footer).contains("14 Quay Street, Bristol BS1 4AA").contains("hello@harbourpine.co.uk")
            .contains("+44 117 496 0123").contains("harbourpine.co.uk");

        // The body holds no text at all: the page is for writing on.
        String body = part(parts, "document");
        assertThat(body).doesNotContain("<w:t>").doesNotContain("<w:t ").doesNotContain("<w:drawing");
        assertThat(body).contains("w:pgSz").contains("11906").contains("16838");

        // Styles in the brand's fonts, with named fallbacks.
        String styles = part(parts, "styles");
        assertThat(styles).contains("w:styleId=\"Normal\"").contains("w:styleId=\"Heading1\"").contains("w:styleId=\"Heading2\"")
            .contains("Inter").contains("Fraunces").contains("1F5C4A".toLowerCase().toUpperCase());
        String fonts = part(parts, "fontTable");
        assertThat(fonts).contains("Fraunces").contains("w:altName").contains("Georgia");
    }

    @Test
    void theWordTemplateOpensAndKeepsItsPartsWhenWordsReadItBack() throws Exception {
        byte[] docx = writer().write("letterhead", BrandTokens.sampleBrand(), LayoutContent.from(content()), logoPng(), 2.0);
        try (var doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(new ByteArrayInputStream(docx))) {
            assertThat(doc.getHeaderList()).hasSize(1);
            assertThat(doc.getFooterList()).hasSize(1);
            assertThat(doc.getParagraphs()).allMatch(p -> p.getText().isEmpty());
            assertThat(doc.getStyles().getStyle("Heading1")).isNotNull();
            assertThat(doc.getStyles().getStyle("Normal")).isNotNull();
        }
    }

    @Test
    void withoutARasterLogoTheNameIsTypedInTheHeader() throws Exception {
        byte[] docx = writer().write("letterhead", BrandTokens.sampleBrand(), LayoutContent.from(content()), null, 0);
        String header = part(unzip(docx), "header");
        assertThat(header).contains("Harbour &amp; Pine").doesNotContain("<w:drawing>");
    }

    @Test
    void standInContactDetailsAreNeverPrinted() throws Exception {
        Map<String, Object> contact = new LinkedHashMap<>();
        contact.put("phone", "+44 0000 000000");
        contact.put("email", "name@example.com");
        contact.put("web", "www.yourwebsite.com");
        contact.put("address", "123 Example Street");
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("contact", contact);
        LetterheadBand.Text t = LetterheadBand.textOf(BrandTokens.sampleBrand(), LayoutContent.from(c).contact());
        assertThat(String.join(" ", t.footerLines())).doesNotContain("0000").doesNotContain("example").doesNotContain("yourwebsite");

        String footer = part(unzip(writer().write("letterhead", BrandTokens.sampleBrand(), LayoutContent.from(c), null, 0)), "footer");
        assertThat(footer).doesNotContain("0000").doesNotContain("example.com");
    }

    @Test
    void aDescriptorThatRepeatsTheNameIsLeftOut() {
        BrandTokens b = new BrandTokens("One Way Coffee", "Coffee for one way", "#1f5c4a", null, null, null, null, "Inter", "Inter",
            null, null, null, false);
        assertThat(LetterheadBand.textOf(b, null).descriptor()).isNull();
        assertThat(LetterheadBand.textOf(BrandTokens.sampleBrand(), null).descriptor()).isEqualTo("Slow-roasted coffee, by the water");
    }

    @Test
    void theLibraryNamesTheLetterheadsThreeDownloadsInOrder() {
        assertThat(OfficeFiles.downloadOrder("letterhead")).containsExactly("docx", "header-footer", "pdf");
        assertThat(OfficeFiles.downloadOrder("LETTERHEAD")).containsExactly("docx", "header-footer", "pdf");
        assertThat(OfficeFiles.labelOf("letterhead", "docx")).isEqualTo("Word template");
        assertThat(OfficeFiles.labelOf("letterhead", "header-footer")).isEqualTo("Header & footer images");
        assertThat(OfficeFiles.labelOf("letterhead", "pdf")).isEqualTo("Print PDF");
        assertThat(OfficeFiles.labelOf("letterhead", "content")).isNull();
        // Other kinds keep the library's own names.
        assertThat(OfficeFiles.labelOf("invoice", "pdf")).isNull();
        assertThat(OfficeFiles.downloadOrder("invoice")).isEmpty();
    }

    @Test
    void otherKindsHaveNoOfficeFiles() {
        ObjectProvider<HtmlPageRasterizer> none = mock(ObjectProvider.class);
        OfficeFiles files = new OfficeFiles(writer(), none, false);
        assertThat(files.supports("letterhead")).isTrue();
        assertThat(files.supports("LETTERHEAD")).isTrue();
        assertThat(files.supports("invoice")).isFalse();
        assertThat(files.make("invoice", BrandTokens.sampleBrand(), content())).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void withoutABrowserTheWordTemplateAndSvgImagesStillCome() throws Exception {
        ObjectProvider<HtmlPageRasterizer> none = mock(ObjectProvider.class);
        List<OfficeFiles.Extra> extras = new OfficeFiles(writer(), none, false).make("letterhead", BrandTokens.sampleBrand(), content());
        assertThat(extras).extracting(OfficeFiles.Extra::key).containsExactly("docx", "header-footer");
        Map<String, String> zip = unzip(extras.get(1).bytes());
        assertThat(zip.keySet()).allMatch(k -> k.endsWith(".svg")).hasSize(2);
    }

    @Test
    @SuppressWarnings("unchecked")
    void thePrintPageHasABlankMiddleAndThePicturesAndSamplesAreMade() throws Exception {
        PlaywrightPageRasterizer rasterizer;
        try {
            rasterizer = new PlaywrightPageRasterizer();
            rasterizer.png("<html><body>ok</body></html>", 10, 10, 1, null, false);
        } catch (Throwable e) {
            Assumptions.abort("Chromium is not available: " + e.getMessage());
            return;
        }
        try {
            ObjectMapper mapper = new ObjectMapper();
            ObjectProvider<HtmlPageRasterizer> raster = mock(ObjectProvider.class);
            when(raster.getIfAvailable()).thenReturn(rasterizer);
            AssetKindCatalog catalog = new AssetKindCatalog(mapper);
            DefaultLayoutRenderer renderer = new DefaultLayoutRenderer(raster, catalog, mapper, false);

            BrandTokens brand = BrandTokens.sampleBrand();
            AssetKindCatalog.AssetKind kind = catalog.find("letterhead").orElseThrow();
            PrintTemplate t = new PrintTemplate();
            t.setName(kind.label());
            t.setAssetKind("letterhead");
            t.setPrintSpecJson(kind.specJson());
            DefaultLayoutRenderer.RenderSet out = renderer.renderAll(t, brand.toMap(), content(), false);

            Files.createDirectories(SAMPLES);
            Files.write(SAMPLES.resolve("letterhead.pdf"), out.pdf());
            Files.write(SAMPLES.resolve("letterhead-preview.png"), out.previewPng());

            // The middle of the printed page is blank paper: nothing between the bands.
            try (PDDocument pdf = PDDocument.load(out.pdf())) {
                assertThat(pdf.getNumberOfPages()).isEqualTo(1);
                BufferedImage page = new PDFRenderer(pdf).renderImageWithDPI(0, 50);
                // The print PDF has a bleed and marks around the trim box, so measure from the trim box.
                var media = pdf.getPage(0).getMediaBox();
                var trim = pdf.getPage(0).getTrimBox();
                double pxPerPt = 50 / 72.0, pxPerMm = 50 / 25.4;
                int left = (int) Math.round((trim.getLowerLeftX() - media.getLowerLeftX()) * pxPerPt);
                int right = (int) Math.round((trim.getUpperRightX() - media.getLowerLeftX()) * pxPerPt);
                int trimTop = (int) Math.round((media.getUpperRightY() - trim.getUpperRightY()) * pxPerPt);
                int top = trimTop + (int) Math.ceil((LetterheadBand.HEADER_MM + 2) * pxPerMm);
                int bottom = trimTop + (int) Math.floor((297 - LetterheadBand.FOOTER_MM - 2) * pxPerMm);
                assertThat(inkIn(page, left, top, right, bottom)).as("ink between header and footer").isZero();
                assertThat(inkIn(page, left, trimTop, right, top)).as("ink in the header").isPositive();
                assertThat(inkIn(page, left, bottom, right, trimTop + (int) Math.round(297 * pxPerMm))).as("ink in the footer").isPositive();
            }
            BufferedImage preview = ImageIO.read(new ByteArrayInputStream(out.previewPng()));
            assertThat(preview).isNotNull();

            // Other document kinds keep their own layout.
            PrintTemplate inv = new PrintTemplate();
            inv.setName("Invoice");
            inv.setAssetKind("invoice");
            inv.setPrintSpecJson(catalog.find("invoice").map(AssetKindCatalog.AssetKind::specJson)
                .orElse("{\"trim\":{\"w\":210,\"h\":297,\"unit\":\"mm\"},\"safe\":12}"));
            String invoiceHtml = renderer.renderAll(inv, brand.toMap(), Map.of("headline", "Invoice 001"), false).html();
            assertThat(invoiceHtml).doesNotContain("class=\"lh\"").doesNotContain("lh-gap");
            assertThat(out.html()).contains("class=\"lh\"").contains("lh-gap");

            // The pictures and the Word template.
            OfficeFiles files = new OfficeFiles(writer(), raster, false);
            List<OfficeFiles.Extra> extras = files.make("letterhead", brand, content());
            assertThat(extras).extracting(OfficeFiles.Extra::key).containsExactly("docx", "header-footer");
            Map<String, String> images = unzip(extras.get(1).bytes());
            assertThat(images.keySet()).anyMatch(k -> k.endsWith("-header.png")).anyMatch(k -> k.endsWith("-header.svg"))
                .anyMatch(k -> k.endsWith("-footer.png")).anyMatch(k -> k.endsWith("-footer.svg"));
            Map<String, byte[]> raw = new LinkedHashMap<>();
            try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(extras.get(1).bytes()))) {
                for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) raw.put(e.getName(), in.readAllBytes());
            }
            for (Map.Entry<String, byte[]> e : raw.entrySet()) {
                if (!e.getKey().endsWith(".png")) continue;
                BufferedImage png = ImageIO.read(new ByteArrayInputStream(e.getValue()));
                // 210 mm at about 290 dpi, on a transparent ground.
                assertThat(png.getWidth()).isBetween(2300, 2500);
                assertThat(png.getColorModel().hasAlpha()).isTrue();
                assertThat(new Color(png.getRGB(2, 2), true).getAlpha()).isZero();
            }

            Files.createDirectories(SAMPLES);
            Files.write(SAMPLES.resolve("letterhead.pdf"), out.pdf());
            Files.write(SAMPLES.resolve("letterhead-preview.png"), out.previewPng());
            Files.write(SAMPLES.resolve("letterhead.docx"), extras.get(0).bytes());
            for (Map.Entry<String, byte[]> e : raw.entrySet()) Files.write(SAMPLES.resolve(e.getKey()), e.getValue());
        } finally {
            rasterizer.close();
        }
    }

    /** Pixels in the box that are not close to white. */
    private static int inkIn(BufferedImage img, int x0, int y0, int x1, int y1) {
        int n = 0;
        for (int y = Math.max(0, y0); y < Math.min(img.getHeight(), y1); y++) {
            for (int x = Math.max(0, x0); x < Math.min(img.getWidth(), x1); x++) {
                int rgb = img.getRGB(x, y);
                int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
                if (r < 245 || g < 245 || b < 245) n++;
            }
        }
        return n;
    }
}
