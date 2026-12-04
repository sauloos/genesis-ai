package ai.genesisbrands.fulfilment.render;

import java.util.ArrayList;
import java.util.List;

/**
 * The page a {@link PrintSpec} renders onto, in millimetres from the page's top-left corner.
 * <p>
 * The page is the trim plus, on every side, a {@link #margin()}: the bleed alone, or, when crop
 * marks are drawn, the bleed plus a slug that holds the marks. Marks sit outside the bleed
 * ({@value #MARK_GAP} mm gap, {@value #MARK_LENGTH} mm long), so they never print on the product.
 * Everything here is pure arithmetic and is unit-tested.
 */
public record PageGeometry(double trimW, double trimH, double bleed, double safe, boolean marks, boolean digital) {

    /** Gap between the bleed edge and the start of a crop mark. */
    public static final double MARK_GAP = 1.0;
    /** Length of one crop mark line. */
    public static final double MARK_LENGTH = 5.0;
    /** Space kept between the end of a mark and the page edge. */
    public static final double MARK_MARGIN = 1.0;

    static final double MM_PER_INCH = 25.4;
    static final double CSS_PX_PER_INCH = 96.0;
    static final double PT_PER_INCH = 72.0;
    /** Device scale factor bounds for raster output. */
    static final double MIN_SCALE = 0.05;
    static final double MAX_PREVIEW_SCALE = 4.0;

    /** An axis-aligned rectangle in millimetres. */
    public record Rect(double x, double y, double w, double h) {
        public double right() { return x + w; }
        public double bottom() { return y + h; }
    }

    /** A crop-mark line segment in millimetres. */
    public record Line(double x1, double y1, double x2, double y2) {}

    /**
     * The geometry for a spec. A proof always shows crop marks on a physical product, so the
     * client sees where the trim falls; a print file shows them when the spec asks.
     */
    public static PageGeometry of(PrintSpec spec, boolean proof) {
        boolean marks = !spec.digital() && (spec.cropMarks() || proof);
        return new PageGeometry(spec.trimWmm(), spec.trimHmm(), spec.bleedMm(), spec.safeMm(), marks, spec.digital());
    }

    /**
     * Embroidery's inset. A partner's embroidery area is already the field the machine can sew,
     * with its own margin to the seams and brim, so the design runs to it, just clear of the edge.
     */
    public static final double STITCH_SAFE_MM = 0.5;

    /** This page with embroidery's inset, unless the spec's own inset is smaller. */
    public PageGeometry stitched() {
        return new PageGeometry(trimW, trimH, bleed, Math.min(safe, STITCH_SAFE_MM), marks, digital);
    }

    /** Distance from each page edge to the trim. */
    public double margin() {
        return marks ? bleed + MARK_GAP + MARK_LENGTH + MARK_MARGIN : bleed;
    }

    public double pageW() { return trimW + 2 * margin(); }
    public double pageH() { return trimH + 2 * margin(); }

    public Rect page() { return new Rect(0, 0, pageW(), pageH()); }

    public Rect trim() { return new Rect(margin(), margin(), trimW, trimH); }

    public Rect bleedBox() {
        double m = margin() - bleed;
        return new Rect(m, m, trimW + 2 * bleed, trimH + 2 * bleed);
    }

    /** The live area: inside the trim by the safe inset. Text and logos stay inside it. */
    public Rect safeArea() {
        return new Rect(margin() + safe, margin() + safe, trimW - 2 * safe, trimH - 2 * safe);
    }

    /** Eight crop-mark lines (two per corner), extending the trim edges outward past the bleed. */
    public List<Line> cropMarks() {
        if (!marks) return List.of();
        Rect t = trim();
        double near = bleed + MARK_GAP;
        double far = near + MARK_LENGTH;
        List<Line> out = new ArrayList<>(8);
        double[] xs = {t.x(), t.right()};
        double[] ys = {t.y(), t.bottom()};
        for (double x : xs) {
            for (double y : ys) {
                double sx = x == t.x() ? -1 : 1;
                double sy = y == t.y() ? -1 : 1;
                out.add(new Line(x + sx * near, y, x + sx * far, y));   // horizontal, along the trim's y edge
                out.add(new Line(x, y + sy * near, x, y + sy * far));   // vertical, along the trim's x edge
            }
        }
        return out;
    }

    /** A rectangle as a PDF box {@code [llx, lly, width, height]} in points (PDF y grows upward). */
    public float[] pdfBox(Rect r) {
        double k = PT_PER_INCH / MM_PER_INCH;
        return new float[]{(float) (r.x() * k), (float) ((pageH() - r.bottom()) * k), (float) (r.w() * k), (float) (r.h() * k)};
    }

    /** Millimetres to CSS pixels (96 per inch). */
    public static double cssPx(double mm) {
        return mm * CSS_PX_PER_INCH / MM_PER_INCH;
    }

    /** Viewport for the whole page, in whole CSS pixels. */
    public int viewportW() { return (int) Math.ceil(cssPx(pageW()) - 1e-6); }
    public int viewportH() { return (int) Math.ceil(cssPx(pageH()) - 1e-6); }

    /**
     * Device scale factor that makes the longest side of {@code region} about {@code maxPx}
     * device pixels, between {@value #MIN_SCALE} and {@value #MAX_PREVIEW_SCALE}. A digital spec
     * renders at exactly 1, so a 1080 px post is a 1080 px PNG.
     */
    public double previewScale(Rect region, int maxPx) {
        if (digital) return 1.0;
        double longest = Math.max(cssPx(region.w()), cssPx(region.h()));
        return clamp(maxPx / longest, MIN_SCALE, MAX_PREVIEW_SCALE);
    }

    /** Device scale factor for a raster print file at {@code dpi} (1 for a digital spec). */
    public double printScale(int dpi) {
        if (digital) return 1.0;
        return Math.max(MIN_SCALE, dpi / CSS_PX_PER_INCH);
    }

    /** Pixel size of {@code region} at a device scale factor, rounded. */
    public static int[] pixelSize(Rect region, double scale) {
        return new int[]{(int) Math.round(cssPx(region.w()) * scale), (int) Math.round(cssPx(region.h()) * scale)};
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
