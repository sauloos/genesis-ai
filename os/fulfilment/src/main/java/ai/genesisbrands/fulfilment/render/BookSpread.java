package ai.genesisbrands.fulfilment.render;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Optional;

/**
 * Two facing inside pages of a book PDF, side by side, for an open-book photo. Page 1 of the PDF
 * is the front cover, so the inside spreads are pages 2-3, 4-5 and so on. Of the first few
 * spreads it picks the one with the most on it (the most varied colour), so the photo shows
 * real content rather than a blank contents page, and shades the gutter where the paper curves
 * into the binding.
 */
public final class BookSpread {

    /** How many inside spreads are considered. */
    static final int CANDIDATES = 6;
    private static final float SCORE_DPI = 24;
    private static final float DPI = 110;

    private BookSpread() {}

    /** The chosen spread, or empty when the PDF has fewer than three pages (no inside spread). */
    public static Optional<BufferedImage> of(byte[] pdf) throws IOException {
        try (PDDocument doc = PDDocument.load(pdf)) {
            int pages = doc.getNumberOfPages();
            if (pages < 3) return Optional.empty();
            PDFRenderer r = new PDFRenderer(doc);
            int best = 1;
            double bestScore = -1;
            for (int left = 1, n = 0; left + 1 < pages && n < CANDIDATES; left += 2, n++) {
                double s = score(r.renderImageWithDPI(left, SCORE_DPI, ImageType.RGB))
                    + score(r.renderImageWithDPI(left + 1, SCORE_DPI, ImageType.RGB));
                if (s > bestScore) {
                    bestScore = s;
                    best = left;
                }
            }
            return Optional.of(join(r.renderImageWithDPI(best, DPI, ImageType.RGB),
                r.renderImageWithDPI(best + 1, DPI, ImageType.RGB)));
        }
    }

    /** The two pages side by side at the left page's height, with a shaded gutter. */
    static BufferedImage join(BufferedImage left, BufferedImage right) {
        int h = left.getHeight();
        int rw = (int) Math.round(right.getWidth() * (h / (double) right.getHeight()));
        int w = left.getWidth() + rw;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(left, 0, 0, null);
        g.drawImage(right, left.getWidth(), 0, rw, h, null);
        int mid = left.getWidth();
        int band = Math.max(4, w / 14);
        g.setPaint(new GradientPaint(mid - band, 0, new Color(0, 0, 0, 0), mid, 0, new Color(0, 0, 0, 90)));
        g.fillRect(mid - band, 0, band, h);
        g.setPaint(new GradientPaint(mid, 0, new Color(0, 0, 0, 70), mid + band, 0, new Color(0, 0, 0, 0)));
        g.fillRect(mid, 0, band, h);
        g.dispose();
        return out;
    }

    /** The spread of colour on a page: a blank page scores near zero. */
    static double score(BufferedImage img) {
        long n = 0;
        double sum = 0;
        double sq = 0;
        for (int y = 0; y < img.getHeight(); y += 2) {
            for (int x = 0; x < img.getWidth(); x += 2) {
                int rgb = img.getRGB(x, y);
                int v = ((rgb >> 16) & 0xff) + ((rgb >> 8) & 0xff) + (rgb & 0xff);
                sum += v;
                sq += (double) v * v;
                n++;
            }
        }
        if (n == 0) return 0;
        double mean = sum / n;
        return Math.sqrt(Math.max(0, sq / n - mean * mean));
    }
}
