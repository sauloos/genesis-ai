package ai.genesisbrands.fulfilment.render;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Optional;

/**
 * Single pages of a book PDF as images: the back cover for a back-cover photo, and every page for
 * "Look inside". Page 1 of a book PDF is its front cover and the last page its back cover.
 */
public final class BookPages {

    /** Resolution of a page shown on screen: sharp in a drawer, small enough to load fast. */
    public static final float SCREEN_DPI = 110;

    private BookPages() {}

    /** How many pages the PDF has. */
    public static int count(byte[] pdf) throws IOException {
        try (PDDocument doc = PDDocument.load(pdf)) {
            return doc.getNumberOfPages();
        }
    }

    /** Page {@code index} (from 0), or empty when the PDF has no such page. */
    public static Optional<BufferedImage> page(byte[] pdf, int index, float dpi) throws IOException {
        try (PDDocument doc = PDDocument.load(pdf)) {
            if (index < 0 || index >= doc.getNumberOfPages()) return Optional.empty();
            return Optional.of(new PDFRenderer(doc).renderImageWithDPI(index, dpi, ImageType.RGB));
        }
    }

    /** The back cover (the last page), or empty when the PDF has a single page and so no back. */
    public static Optional<BufferedImage> back(byte[] pdf) throws IOException {
        try (PDDocument doc = PDDocument.load(pdf)) {
            int n = doc.getNumberOfPages();
            if (n < 2) return Optional.empty();
            return Optional.of(new PDFRenderer(doc).renderImageWithDPI(n - 1, SCREEN_DPI, ImageType.RGB));
        }
    }
}
