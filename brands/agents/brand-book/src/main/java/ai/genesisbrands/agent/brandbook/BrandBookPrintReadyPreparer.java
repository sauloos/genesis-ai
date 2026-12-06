package ai.genesisbrands.agent.brandbook;

import ai.genesisbrands.platform.print.CoverDimensions;
import ai.genesisbrands.platform.print.PrintReadyPreparer;
import ai.genesisbrands.platform.print.SpineDesign;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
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
 *       back cover filling the back face exactly, the front cover the front face, each cover's
 *       edges running on over the wrap and the hinge, and the spine as its designer specified it
 *       ({@link SpineDesign}: colour, mark at the head, title, foot, rules), set at this book's
 *       spine width; without a design, the colour at the front cover's spine edge with the brand's
 *       name down it when it is wide enough.</li>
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

    /** A Google Fonts family name to its TrueType bytes, or null. */
    private final java.util.function.Function<String, byte[]> fonts;

    public BrandBookPrintReadyPreparer() {
        this(SpineFonts.GOOGLE);
    }

    BrandBookPrintReadyPreparer(java.util.function.Function<String, byte[]> fonts) {
        this.fonts = fonts;
    }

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
            files.put(COVER, cover(src, r.cover().apply(printed), r.spine()));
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

    private byte[] cover(PDDocument src, CoverDimensions c, SpineDesign design) throws IOException {
        float w = mm(c.widthMm());
        float h = mm(c.heightMm());
        float inset = mm(c.faceInsetMm());
        float faceW = mm(c.faceWidthMm());
        float faceH = mm(c.faceHeightMm());
        float backX = mm(c.backFaceXMm());
        float spineX = mm(c.spineXMm());
        float spine = mm(c.spineMm());
        float frontX = mm(c.frontFaceXMm());
        Color spineColour = spineColour(src);
        try (PDDocument out = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(w, h));
            out.addPage(page);
            LayerUtility layers = new LayerUtility(out);
            PDFormXObject front = layers.importPageAsForm(src, 0);
            PDFormXObject back = layers.importPageAsForm(src, src.getNumberOfPages() - 1);
            try (PDPageContentStream cs = new PDPageContentStream(out, page)) {
                // Each cover page fills its visible face exactly; its edges run on into the wrap
                // round the board and into the hinge, so nothing printed there is blank.
                face(out, cs, src, src.getNumberOfPages() - 1, back,
                    new float[]{0, backX, backX + faceW, spineX}, new float[]{0, inset, inset + faceH, h}, 2);
                Color frontEdge = face(out, cs, src, 0, front,
                    new float[]{spineX + spine, frontX, frontX + faceW, w}, new float[]{0, inset, inset + faceH, h}, 0);
                if (frontEdge != null) spineColour = frontEdge; // the spine runs on from the front hinge
                if (design != null) {
                    designedSpine(out, cs, src, design, c);
                } else {
                    cs.setNonStrokingColor(spineColour);
                    cs.addRect(spineX, 0, spine, h);
                    cs.fill();
                    spineText(out, cs, src, spineColour, c);
                }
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

    /** How finely a cover's edges are sampled for the wrap and the hinge (they fold round the board, so plenty). */
    static final float EDGE_DPI = 100;

    /**
     * Draws a page onto its face (the middle cell of {@code xs} x {@code ys}) and runs the page's
     * edge on over the wrap round it, corners included: the face's outer few millimetres, mirrored
     * across its edge (the usual way to make bleed from a finished page). The hinge beside the
     * spine ({@code hingeCol}) takes the colour of the face's edge instead, as it shows; that colour
     * is returned (null when the page cannot be drawn).
     * {@code xs} and {@code ys} are the four edges of three columns and
     * three rows.
     */
    private static Color face(PDDocument out, PDPageContentStream cs, PDDocument src, int pageIndex, PDFormXObject form,
                              float[] xs, float[] ys, int hingeCol) throws IOException {
        float fw = xs[2] - xs[1], fh = ys[2] - ys[1];
        BufferedImage edges = visible(src, pageIndex, form.getBBox(), fw, fh);
        if (edges == null) {
            fill(cs, form, xs[1], ys[1], fw, fh);
            return null;
        }
        int iw = edges.getWidth(), ih = edges.getHeight();
        Color hinge = average(edges, hingeCol == 0 ? 0 : iw - 2, 2);
        double kx = iw / (double) fw, ky = ih / (double) fh; // image pixels per point on the face
        for (int col = 0; col < 3; col++) {
            for (int row = 0; row < 3; row++) {
                if (col == 1 && row == 1) continue;
                float cw = xs[col + 1] - xs[col], ch = ys[row + 1] - ys[row];
                if (cw <= 0.01f || ch <= 0.01f) continue;
                // Each band runs a little under its neighbours (the face is drawn over it last), so
                // no hairline shows where two fills only touch.
                float x0 = xs[col] - SEAM_PT, y0 = ys[row] - SEAM_PT, bwPt = cw + 2 * SEAM_PT, bhPt = ch + 2 * SEAM_PT;
                if (col == hingeCol) {
                    // The hinge shows on the closed book: a calm band in the colour of the face's edge.
                    cs.setNonStrokingColor(hinge);
                    cs.addRect(x0, y0, bwPt, bhPt);
                    cs.fill();
                    continue;
                }
                // The wrap: the face's outermost few millimetres, mirrored out across its edge.
                int bw = col == 1 ? iw : (int) Math.min(iw, Math.max(1, Math.round(Math.min(cw, MIRROR_PT) * kx)));
                int bh = row == 1 ? ih : (int) Math.min(ih, Math.max(1, Math.round(Math.min(ch, MIRROR_PT) * ky)));
                int sx = col == 2 ? iw - bw : 0;
                int sy = row == 2 ? 0 : row == 0 ? ih - bh : 0; // PDF rows run bottom up, image rows top down
                BufferedImage band = mirror(edges.getSubimage(sx, sy, bw, bh), col != 1, row != 1);
                cs.drawImage(LosslessFactory.createFromImage(out, band), x0, y0, bwPt, bhPt);
            }
        }
        fill(cs, form, xs[1], ys[1], fw, fh);
        return hinge;
    }

    /** How far each wrap or hinge band runs under its neighbours (0.2 mm), so adjacent fills never leave a seam. */
    static final float SEAM_PT = mm(0.2f);

    /** How much of a face's edge is mirrored into the wrap; less than the wrap, so text inside the page's margin stays out. */
    private static final float MIRROR_PT = mm(4);

    /** The average colour of {@code cols} columns of {@code img} from {@code x}. */
    private static Color average(BufferedImage img, int x, int cols) {
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int i = Math.max(0, x); i < Math.min(img.getWidth(), x + cols); i++) {
            for (int y = 0; y < img.getHeight(); y++) {
                int rgb = img.getRGB(i, y);
                r += (rgb >> 16) & 0xff;
                g += (rgb >> 8) & 0xff;
                b += rgb & 0xff;
                n++;
            }
        }
        return n == 0 ? Color.WHITE : new Color((int) (r / n), (int) (g / n), (int) (b / n));
    }

    /** A copy of {@code img} flipped left to right and/or top to bottom. */
    private static BufferedImage mirror(BufferedImage img, boolean across, boolean down) {
        int w = img.getWidth(), h = img.getHeight();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, img.getRGB(across ? w - 1 - x : x, down ? h - 1 - y : y));
            }
        }
        return out;
    }

    /**
     * The part of the page that shows on a face of {@code fw} x {@code fh} points once it is
     * scaled to cover it and centred, rendered at {@link #EDGE_DPI}; null if it cannot be drawn.
     */
    private static BufferedImage visible(PDDocument src, int pageIndex, PDRectangle box, float fw, float fh) {
        try {
            float s = Math.max(fw / box.getWidth(), fh / box.getHeight());
            BufferedImage img = new PDFRenderer(src).renderImageWithDPI(pageIndex, EDGE_DPI, ImageType.RGB);
            double px = img.getWidth() / (double) box.getWidth();
            int w = (int) Math.max(1, Math.round(fw / s * px));
            int h = (int) Math.max(1, Math.round(fh / s * img.getHeight() / (double) box.getHeight()));
            w = Math.min(w, img.getWidth());
            h = Math.min(h, img.getHeight());
            return img.getSubimage((img.getWidth() - w) / 2, (img.getHeight() - h) / 2, w, h);
        } catch (Exception | LinkageError e) {
            return null;
        }
    }

    /** Spines narrower than this get colour only: a name would be too small to read or might wrap onto the faces. */
    static final double MIN_TEXT_SPINE_MM = 6;
    private static final String TITLE_SUFFIX = "brand identity guidelines";

    /**
     * Sets the brand name down the spine, reading top to bottom, in the cover's heading face
     * (fetched from Google Fonts) when the spine is wide enough; colour only otherwise, or when
     * the name or the face cannot be found.
     */
    private void spineText(PDDocument out, PDPageContentStream cs, PDDocument src, Color bg, CoverDimensions c) {
        if (c.spineMm() < MIN_TEXT_SPINE_MM) return;
        String name = brandName(src);
        if (name == null) return;
        try {
            byte[] ttf = null;
            String family = SpineFonts.familyOf(headingFont(src));
            if (family != null) ttf = fonts.apply(family);
            if (ttf == null) ttf = fonts.apply(SpineFonts.FALLBACK_FAMILY);
            if (ttf == null) return;
            PDType0Font font = PDType0Font.load(out, new java.io.ByteArrayInputStream(ttf), true);
            float em = mm(Math.min(c.spineMm() * 0.5, 7));
            float room = mm(c.faceHeightMm()) * 0.8f;
            float len = font.getStringWidth(name) / 1000 * em;
            if (len > room) {
                em *= room / len;
                len = room;
            }
            if (em < mm(2)) return;
            float cap = font.getFontDescriptor() != null && font.getFontDescriptor().getCapHeight() > 0
                ? font.getFontDescriptor().getCapHeight() / 1000 * em : 0.7f * em;
            float cx = mm(c.spineXMm() + c.spineMm() / 2);
            float cy = mm(c.heightMm()) / 2;
            double lum = (0.2126 * bg.getRed() + 0.7152 * bg.getGreen() + 0.0722 * bg.getBlue()) / 255;
            cs.setNonStrokingColor(lum > 0.55 ? new Color(26, 26, 26) : Color.WHITE);
            cs.beginText();
            cs.setFont(font, em);
            // Rotated a quarter turn clockwise: the line runs down the spine, the letters' tops face the front cover.
            cs.setTextMatrix(new Matrix(0, -1, 1, 0, cx - cap / 2, cy + len / 2));
            cs.showText(name);
            cs.endText();
        } catch (Exception e) {
            // a name that cannot be set leaves the spine its colour
        }
    }

    /** Room kept clear at the head and the foot of the spine, inside the visible face height. */
    static final double SPINE_MARGIN_MM = 10;
    /** Space between the spine's elements. */
    static final double SPINE_GAP_MM = 6;
    /** Spines narrower than this show the design's colour only. */
    static final double MIN_MARK_SPINE_MM = 6;
    /** Spines narrower than this leave the foot line out. */
    static final double MIN_FOOT_SPINE_MM = 8;

    /**
     * Draws a designed spine at this book's width: the colour over the whole strip, then (when it
     * is wide enough) the mark at the head, the foot line, the title centred between them and the
     * rules. Text reads top to bottom; the ink is swapped for black or white when it would not read.
     */
    void designedSpine(PDDocument out, PDPageContentStream cs, PDDocument src, SpineDesign d, CoverDimensions c) throws IOException {
        float x = mm(c.spineXMm()), sw = mm(c.spineMm()), h = mm(c.heightMm());
        Color bg = hex(d.background(), spineColour(src));
        cs.setNonStrokingColor(bg);
        cs.addRect(x, 0, sw, h);
        cs.fill();
        if (c.spineMm() < MIN_MARK_SPINE_MM) return;
        Color ink = readable(hex(d.ink(), Color.WHITE), bg);
        Color accent = hex(d.accent(), ink);
        float cx = x + sw / 2;
        float top = h - mm(c.faceInsetMm()), bottom = mm(c.faceInsetMm());
        float margin = mm(SPINE_MARGIN_MM), gap = mm(SPINE_GAP_MM);

        float headEnd = top - margin;
        boolean hasMark = false;
        BufferedImage mark = image(d.mark());
        if (mark != null) {
            double a = mark.getWidth() / (double) mark.getHeight();
            PDImageXObject img = LosslessFactory.createFromImage(out, mark);
            cs.saveGraphicsState();
            if (a <= 1.6) {
                // Upright: a symbol or stacked mark, as wide as the spine allows.
                float w = sw * 0.62f, mh = (float) (w / a);
                if (mh > mm(16)) { mh = mm(16); w = (float) (mh * a); }
                cs.drawImage(img, cx - w / 2, top - margin - mh, w, mh);
                headEnd = top - margin - mh;
            } else {
                // A wide logo runs down the spine like the title, its top towards the front cover.
                float t = sw * 0.5f, len = (float) (t * a);
                if (len > mm(42)) { len = mm(42); t = (float) (len / a); }
                cs.transform(new Matrix(0, -1, 1, 0, cx - t / 2, top - margin));
                cs.drawImage(img, 0, 0, len, t);
                headEnd = top - margin - len;
            }
            cs.restoreGraphicsState();
            hasMark = true;
        }

        float footStart = bottom + margin;
        boolean hasFoot = false;
        if (d.foot() != null && c.spineMm() >= MIN_FOOT_SPINE_MM) {
            PDType0Font f = font(out, d.footFamily() != null ? d.footFamily() : d.titleFamily(), src);
            if (f != null) {
                float em = Math.min(sw * 0.26f, mm(2.8));
                String foot = d.foot().length() > 40 ? d.foot().substring(0, 40) : d.foot();
                float track = 0.12f * em;
                float len = runLength(f, foot, em, track);
                if (len < mm(60)) {
                    float start = bottom + margin + len;
                    runDown(cs, f, foot, em, track, ink, cx, start);
                    footStart = start;
                    hasFoot = true;
                }
            }
        }

        if (d.title() != null) {
            PDType0Font f = font(out, d.titleFamily(), src);
            if (f != null) {
                String title = d.upper() ? d.title().toUpperCase(java.util.Locale.ROOT) : d.title();
                float from = hasMark ? headEnd - gap : top - margin;
                float to = hasFoot ? footStart + gap : bottom + margin;
                float room = (from - to) * 0.92f;
                float em = Math.min(sw * 0.5f, mm(7));
                float track = (float) d.tracking() * em;
                float len = runLength(f, title, em, track);
                if (len > room && len > 0) {
                    float k = room / len;
                    em *= k;
                    track *= k;
                    len = room;
                }
                if (em >= mm(2)) {
                    float mid = (from + to) / 2;
                    runDown(cs, f, title, em, track, ink, cx, mid + len / 2);
                    if (d.rules()) {
                        cs.setStrokingColor(accent);
                        cs.setLineWidth(0.4f);
                        float inset = Math.min(mm(1.2), sw * 0.2f);
                        if (hasMark) rule(cs, x + inset, x + sw - inset, headEnd - gap / 2);
                        if (hasFoot) rule(cs, x + inset, x + sw - inset, footStart + gap / 2);
                    }
                }
            }
        }
    }

    private static void rule(PDPageContentStream cs, float x0, float x1, float y) throws IOException {
        cs.moveTo(x0, y);
        cs.lineTo(x1, y);
        cs.stroke();
    }

    /** The length of a line set at {@code em} with {@code track} extra between letters. */
    private static float runLength(PDType0Font f, String s, float em, float track) throws IOException {
        return f.getStringWidth(s) / 1000 * em + track * Math.max(0, s.codePointCount(0, s.length()) - 1);
    }

    /** Sets a line down the spine from {@code yTop}, centred on {@code cx}, the letters' tops towards the front cover. */
    private static void runDown(PDPageContentStream cs, PDType0Font f, String s, float em, float track, Color ink,
                                float cx, float yTop) throws IOException {
        float cap = f.getFontDescriptor() != null && f.getFontDescriptor().getCapHeight() > 0
            ? f.getFontDescriptor().getCapHeight() / 1000 * em : 0.7f * em;
        cs.setNonStrokingColor(ink);
        cs.beginText();
        cs.setFont(f, em);
        cs.setCharacterSpacing(track);
        cs.setTextMatrix(new Matrix(0, -1, 1, 0, cx - cap / 2, yTop));
        cs.showText(s);
        cs.endText();
        cs.setCharacterSpacing(0);
    }

    /** The family's TrueType font, else the cover's heading face, else the fallback; null when none loads. */
    private PDType0Font font(PDDocument out, String family, PDDocument src) {
        try {
            byte[] ttf = family == null || family.isBlank() ? null : fonts.apply(family.trim());
            if (ttf == null) {
                String heading = SpineFonts.familyOf(headingFont(src));
                if (heading != null) ttf = fonts.apply(heading);
            }
            if (ttf == null) ttf = fonts.apply(SpineFonts.FALLBACK_FAMILY);
            return ttf == null ? null : PDType0Font.load(out, new java.io.ByteArrayInputStream(ttf), true);
        } catch (Exception e) {
            return null;
        }
    }

    private static BufferedImage image(byte[] png) {
        if (png == null || png.length == 0) return null;
        try {
            BufferedImage img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
            return img == null || img.getWidth() < 2 || img.getHeight() < 2 ? null : img;
        } catch (Exception e) {
            return null;
        }
    }

    /** {@code #rrggbb} as a colour, else the fallback. */
    static Color hex(String v, Color fallback) {
        if (v == null || !v.trim().matches("#[0-9a-fA-F]{6}")) return fallback;
        return new Color(Integer.parseInt(v.trim().substring(1), 16));
    }

    /** The ink when it reads on the background (contrast 4.5:1 or more), else black or white, whichever reads better. */
    static Color readable(Color ink, Color bg) {
        if (contrast(ink, bg) >= 4.5) return ink;
        Color dark = new Color(26, 26, 26);
        return contrast(Color.WHITE, bg) >= contrast(dark, bg) ? Color.WHITE : dark;
    }

    static double contrast(Color a, Color b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(Color c) {
        return 0.2126 * lin(c.getRed()) + 0.7152 * lin(c.getGreen()) + 0.0722 * lin(c.getBlue());
    }

    private static double lin(int v) {
        double s = v / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    /** The brand's name from the PDF's title ("{Brand} Brand Identity Guidelines"), or null. */
    static String brandName(PDDocument src) {
        String t = src.getDocumentInformation() == null ? null : src.getDocumentInformation().getTitle();
        if (t == null) return null;
        t = t.trim();
        if (t.toLowerCase(java.util.Locale.ROOT).endsWith(TITLE_SUFFIX)) t = t.substring(0, t.length() - TITLE_SUFFIX.length()).trim();
        return t.isEmpty() || t.length() > 60 ? null : t;
    }

    /** The PDF name of the font of the largest text on the front cover, or null. */
    static String headingFont(PDDocument src) {
        try {
            String[] best = {null};
            float[] size = {0};
            org.apache.pdfbox.text.PDFTextStripper strip = new org.apache.pdfbox.text.PDFTextStripper() {
                @Override
                protected void writeString(String text, java.util.List<org.apache.pdfbox.text.TextPosition> positions) {
                    for (org.apache.pdfbox.text.TextPosition p : positions) {
                        if (p.getFont() != null && p.getFontSizeInPt() > size[0] && !p.getUnicode().isBlank()) {
                            size[0] = p.getFontSizeInPt();
                            best[0] = p.getFont().getName();
                        }
                    }
                }
            };
            strip.setStartPage(1);
            strip.setEndPage(1);
            strip.getText(src);
            return best[0];
        } catch (Exception e) {
            return null;
        }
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
