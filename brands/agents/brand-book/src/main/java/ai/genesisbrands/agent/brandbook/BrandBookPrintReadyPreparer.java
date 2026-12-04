package ai.genesisbrands.agent.brandbook;

import ai.genesisbrands.platform.print.CoverDimensions;
import ai.genesisbrands.platform.print.PrintReadyPreparer;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Makes the brand book PDF into a hardcover book's print files. The brand book's first page is its
 * front cover and its last page its back cover; the pages between are the inside.
 * <ul>
 *   <li><b>inside</b>: pages 2 to n-1, each scaled to fill the trim plus bleed (centred, the overflow
 *       cropped), then blank pages to reach the product's minimum and page step;</li>
 *   <li><b>cover</b>: one wraparound sheet at the size the partner gives for that page count: the
 *       back cover on the left panel, the front cover on the right, and the spine filled with the
 *       colour at the front cover's spine edge.</li>
 * </ul>
 * Refuses a book whose pages run the other way to the product (a landscape template on a portrait
 * book), whose shape is too far from the product's, that has fewer than three pages, or more
 * inside pages than the product takes.
 */
@Component
public class BrandBookPrintReadyPreparer implements PrintReadyPreparer {

    /** The print kind the brand book deliverable carries ({@code ClientWorkItem.Asset.printKind}). */
    public static final String KIND = "brand-book";

    /** How far the page shape may differ from the product's before cropping would lose content. */
    static final double MAX_SHAPE_DIFFERENCE = 0.15;
    private static final float PT_PER_MM = 72f / 25.4f;

    @Override
    public boolean handles(String assetKind) {
        return KIND.equals(assetKind);
    }

    @Override
    public Prepared prepare(Request r) {
        if (r.source() == null || r.source().length == 0) throw new IllegalArgumentException("This brand book has no file to print.");
        try (PDDocument src = PDDocument.load(r.source())) {
            int n = src.getNumberOfPages();
            if (n < 3) throw new IllegalArgumentException("This brand book is too short to bind: it needs a cover, inside pages and a back cover.");
            PDRectangle first = src.getPage(0).getMediaBox();
            checkShape(first.getWidth(), first.getHeight(), r.trimWmm(), r.trimHmm());

            int inside = n - 2;
            int step = Math.max(1, r.pageStep());
            int printed = Math.max(inside, Math.max(1, r.minPages()));
            if (printed % step != 0) printed += step - printed % step;
            if (r.maxPages() > 0 && printed > r.maxPages()) {
                throw new IllegalArgumentException("This brand book has " + inside + " inside pages; this book takes at most "
                    + r.maxPages() + ".");
            }

            Map<String, byte[]> files = new LinkedHashMap<>();
            files.put(COVER, cover(src, r.cover().apply(printed)));
            files.put(INSIDE, inside(src, r.trimWmm(), r.trimHmm(), r.bleedMm(), printed));
            return new Prepared(files, printed);
        } catch (IOException e) {
            throw new IllegalArgumentException("This brand book's file could not be read.");
        }
    }

    /** Refuses pages that run the other way to the product, or are too different a shape to crop. */
    static void checkShape(double srcW, double srcH, double trimW, double trimH) {
        boolean srcLandscape = srcW > srcH;
        boolean bookLandscape = trimW > trimH;
        if (srcLandscape != bookLandscape) {
            throw new IllegalArgumentException("This brand book's pages are " + (srcLandscape ? "landscape" : "portrait")
                + " and this book is " + (bookLandscape ? "landscape" : "portrait") + ". Choose a "
                + (srcLandscape ? "landscape" : "portrait") + " book, or a brand book style that fits it.");
        }
        double diff = Math.abs((srcW / srcH) / (trimW / trimH) - 1);
        if (diff > MAX_SHAPE_DIFFERENCE) {
            throw new IllegalArgumentException("This brand book's pages are a different shape to this book, so too much would be cut off.");
        }
    }

    private static byte[] inside(PDDocument src, double trimW, double trimH, double bleed, int printed) throws IOException {
        float w = mm(trimW + 2 * bleed);
        float h = mm(trimH + 2 * bleed);
        try (PDDocument out = new PDDocument()) {
            LayerUtility layers = new LayerUtility(out);
            int last = src.getNumberOfPages() - 1;
            for (int i = 1; i < last; i++) {
                PDPage page = new PDPage(new PDRectangle(w, h));
                out.addPage(page);
                PDFormXObject form = layers.importPageAsForm(src, i);
                try (PDPageContentStream cs = new PDPageContentStream(out, page)) {
                    fill(cs, form, 0, 0, w, h);
                }
            }
            while (out.getNumberOfPages() < printed) out.addPage(new PDPage(new PDRectangle(w, h)));
            return bytes(out);
        }
    }

    private static byte[] cover(PDDocument src, CoverDimensions c) throws IOException {
        float w = mm(c.widthMm());
        float h = mm(c.heightMm());
        float panel = mm(c.panelWidthMm());
        float spine = mm(c.spineMm());
        Color spineColour = spineColour(src);
        try (PDDocument out = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(w, h));
            out.addPage(page);
            LayerUtility layers = new LayerUtility(out);
            PDFormXObject front = layers.importPageAsForm(src, 0);
            PDFormXObject back = layers.importPageAsForm(src, src.getNumberOfPages() - 1);
            try (PDPageContentStream cs = new PDPageContentStream(out, page)) {
                fill(cs, back, 0, 0, panel, h);
                cs.setNonStrokingColor(spineColour);
                cs.addRect(panel, 0, spine, h);
                cs.fill();
                fill(cs, front, panel + spine, 0, w - panel - spine, h);
            }
            return bytes(out);
        }
    }

    /** Draws a page so it covers the box, centred, cropped to the box. */
    private static void fill(PDPageContentStream cs, PDFormXObject form, float x, float y, float w, float h) throws IOException {
        PDRectangle box = form.getBBox();
        float scale = Math.max(w / box.getWidth(), h / box.getHeight());
        float dx = x + (w - box.getWidth() * scale) / 2 - box.getLowerLeftX() * scale;
        float dy = y + (h - box.getHeight() * scale) / 2 - box.getLowerLeftY() * scale;
        cs.saveGraphicsState();
        cs.addRect(x, y, w, h);
        cs.clip();
        cs.transform(new Matrix(scale, 0, 0, scale, dx, dy));
        cs.drawForm(form);
        cs.restoreGraphicsState();
    }

    /** The average colour down the front cover's left edge (where it meets the spine); white if it cannot be drawn. */
    static Color spineColour(PDDocument src) {
        try {
            BufferedImage img = new PDFRenderer(src).renderImageWithDPI(0, 18, ImageType.RGB);
            long r = 0, g = 0, b = 0;
            int hgt = img.getHeight();
            int cols = Math.min(2, img.getWidth());
            for (int x = 0; x < cols; x++) {
                for (int y = 0; y < hgt; y++) {
                    int rgb = img.getRGB(x, y);
                    r += (rgb >> 16) & 0xff;
                    g += (rgb >> 8) & 0xff;
                    b += rgb & 0xff;
                }
            }
            int count = Math.max(1, cols * hgt);
            return new Color((int) (r / count), (int) (g / count), (int) (b / count));
        } catch (Exception | LinkageError e) {
            return Color.WHITE;
        }
    }

    private static float mm(double v) {
        return (float) (v * PT_PER_MM);
    }

    private static byte[] bytes(PDDocument doc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        doc.save(out);
        return out.toByteArray();
    }
}
