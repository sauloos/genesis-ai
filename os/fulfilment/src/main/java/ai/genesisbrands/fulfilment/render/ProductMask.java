package ai.genesisbrands.fulfilment.render;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayDeque;

/**
 * Where the product is in a photo, and the photo in another product colour.
 * <p>A mask is a grey image the size of the photo: 255 on the product, 0 elsewhere, soft at the
 * edge. It comes from one of two places:
 * <ul>
 *   <li>{@link #fromMarkedCopy}: an image model repainted the product a flat magenta; the pixels
 *       that turned magenta are the product. The copy is redrawn, not edited in place, so the mask
 *       is cleaned up and feathered to hide a pixel or two of drift.</li>
 *   <li>{@link #fromPoint}: the admin clicks the product; the region grows over neighbours of a
 *       similar colour. Free and exact on studio shots, weak where product and backdrop match.</li>
 * </ul>
 * {@link #recolour} keeps the photo's light and shade and swaps the hue. A light product made darker
 * is shaded in linear light (shade multiplies the colour, highlights add sheen: {@link #shaded});
 * otherwise, in Lab, the product's lightness is mapped around its median onto the target's
 * lightness, and a/b take the target's.
 */
public final class ProductMask {

    private ProductMask() {}

    // ------------------------------------------------------------ masks

    /** The product from a copy of {@code photo} in which the product was painted magenta. */
    public static BufferedImage fromMarkedCopy(BufferedImage photo, BufferedImage marked) {
        int w = photo.getWidth(), h = photo.getHeight();
        BufferedImage m = scaled(marked, w, h);
        boolean[] on = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                on[y * w + x] = magenta(m.getRGB(x, y));
            }
        }
        return finish(clean(on, w, h), w, h);
    }

    /**
     * The region around {@code (sx, sy)} whose colour runs on smoothly from its neighbours and stays
     * near the seed's. {@code tolerance} 1-100: how different a neighbour may be (in Lab ΔE).
     */
    public static BufferedImage fromPoint(BufferedImage photo, int sx, int sy, double tolerance) {
        int w = photo.getWidth(), h = photo.getHeight();
        if (sx < 0 || sy < 0 || sx >= w || sy >= h) throw new IllegalArgumentException("The point is outside the photo.");
        double tol = Math.max(1, Math.min(100, tolerance));
        double[][] lab = new double[w * h][];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) lab[y * w + x] = lab(photo.getRGB(x, y));
        double[] seed = average(lab, w, h, sx, sy);
        boolean[] on = new boolean[w * h];
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        int start = sy * w + sx;
        on[start] = true;
        queue.add(start);
        double step = tol * 0.35;      // between neighbours: folds change slowly, edges jump
        double far = tol * 2.2;        // from the seed's colour, ignoring lightness mostly
        int[] dx = {1, -1, 0, 0}, dy = {0, 0, 1, -1};
        while (!queue.isEmpty()) {
            int i = queue.poll();
            int x = i % w, y = i / w;
            for (int k = 0; k < 4; k++) {
                int nx = x + dx[k], ny = y + dy[k];
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                int j = ny * w + nx;
                if (on[j]) continue;
                if (distance(lab[i], lab[j], 1) > step) continue;
                if (distance(seed, lab[j], 0.35) > far) continue;
                on[j] = true;
                queue.add(j);
            }
        }
        return finish(clean(on, w, h), w, h);
    }

    /** Reads a mask image (any type): its grey level, or its alpha when it has transparency. */
    public static BufferedImage normalise(BufferedImage in, int w, int h) {
        BufferedImage s = scaled(in, w, h);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        boolean alpha = s.getColorModel().hasAlpha();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = s.getRGB(x, y);
                int a = (argb >>> 24) & 0xff;
                int grey = ((argb >> 16 & 0xff) * 299 + (argb >> 8 & 0xff) * 587 + (argb & 0xff) * 114) / 1000;
                int v = alpha ? Math.min(a, grey) : grey;
                out.getRaster().setSample(x, y, 0, v);
            }
        }
        return out;
    }

    /** Both masks together (the brighter of the two at each pixel); same size required. */
    public static BufferedImage union(BufferedImage a, BufferedImage b) {
        int w = a.getWidth(), h = a.getHeight();
        BufferedImage bb = b.getWidth() == w && b.getHeight() == h ? b : normalise(b, w, h);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.getRaster().setSample(x, y, 0,
                    Math.max(a.getRaster().getSample(x, y, 0), bb.getRaster().getSample(x, y, 0)));
            }
        }
        return out;
    }

    /** Share of the photo the mask covers, 0-1 (a sanity check: a mask of nothing or everything is wrong). */
    public static double coverage(BufferedImage mask) {
        long sum = 0;
        int w = mask.getWidth(), h = mask.getHeight();
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) sum += mask.getRaster().getSample(x, y, 0);
        return sum / (255.0 * w * h);
    }

    // ------------------------------------------------------------ recolour

    /** The photo with the masked product in {@code target}, keeping its light and shade. */
    public static BufferedImage recolour(BufferedImage photo, BufferedImage mask, Color target) {
        int w = photo.getWidth(), h = photo.getHeight();
        BufferedImage m = mask.getWidth() == w && mask.getHeight() == h ? mask : normalise(mask, w, h);
        double median = medianLightness(photo, m);
        double[] t = lab(target.getRGB());
        double[] tl = linear(target.getRGB());
        double ym = finv((median + 16) / 116);          // the median's luminance, linear
        boolean shade = median > 50 && luma(tl) < ym;  // a light product made darker
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = photo.getRGB(x, y);
                int a = m.getRaster().getSample(x, y, 0);
                if (a == 0) { out.setRGB(x, y, rgb); continue; }
                int tinted;
                if (shade) {
                    tinted = shaded(luma(linear(rgb)), ym, tl);
                } else {
                    double l = mapLightness(lab(rgb)[0], median, t[0]);
                    tinted = rgb(new double[]{l, t[1], t[2]});
                }
                out.setRGB(x, y, a == 255 ? tinted : mix(rgb, tinted, a / 255.0));
            }
        }
        return out;
    }

    /**
     * A pixel of a light product (luminance {@code y}, the product's median {@code ym}) in a darker
     * colour {@code t} (linear RGB). Cloth is matte colour plus a little sheen, so the two are treated
     * apart, in linear light: shade multiplies the colour, so folds darken and lose their colour as
     * real cloth does, on a slightly steeper curve because a white product's shade is soft; light
     * above the median adds near-white sheen, which is what shows seams, stitching and the light
     * across a dark cap. The old way gave every pixel the swatch's own hue and chroma and only a few
     * levels of lightness, so a dark colour looked painted on.
     */
    static int shaded(double y, double ym, double[] t) {
        double ty = luma(t);
        double[] c = t.clone();
        if (ty < DARK_LIT_Y) {                         // lit very dark cloth reads as charcoal, not #111
            double k = DARK_LIT_Y / Math.max(ty, 1e-6);
            for (int i = 0; i < 3; i++) c[i] *= k;
            ty = DARK_LIT_Y;
        }
        double dark = Math.max(0, Math.min(1, (ym - ty) / ym));
        double s = y / ym;
        double[] o = new double[3];
        if (s <= 1) {
            double f = Math.pow(s, 1 + SHADE_CURVE * dark);
            for (int i = 0; i < 3; i++) o[i] = c[i] * f;
        } else {
            double sheen = SHEEN * dark * (y - ym);
            for (int i = 0; i < 3; i++) o[i] = c[i] * (1 + (1 - dark) * (s - 1)) + sheen;
        }
        return channel(o[0]) << 16 | channel(o[1]) << 8 | channel(o[2]);
    }

    /** How much steeper shade falls on a dark colour than on the light photo (0 = same ratio). */
    static final double SHADE_CURVE = 0.6;
    /** Share of the photo's light above the median that a dark colour shows as sheen. */
    static final double SHEEN = 0.35;
    /** Luminance of Lab L {@link #DARK_LIT}. */
    static final double DARK_LIT_Y = 0.0299;

    private static double[] linear(int rgb) {
        return new double[]{lin((rgb >> 16 & 0xff) / 255.0), lin((rgb >> 8 & 0xff) / 255.0), lin((rgb & 0xff) / 255.0)};
    }

    private static double luma(double[] l) {
        return 0.2126 * l[0] + 0.7152 * l[1] + 0.0722 * l[2];
    }

    /**
     * Shadows scale like reflectance ({@code target * l / median}); highlights rise no faster than
     * that and never past white, so a white shirt made navy keeps navy highlights, not pastel ones.
     */
    static double mapLightness(double l, double median, double target) {
        if (median <= 0.5) return Math.min(100, target + l);
        // Dark cloth photographs lighter than its swatch where the light falls on it: lit black
        // cotton reads as a deep charcoal, not as #111.
        double lit = Math.max(target, DARK_LIT);
        double slope = lit / median;
        double out;
        if (l <= median) {
            out = slope * l;
        } else {
            double room = Math.max(1e-6, 100 - median);
            out = lit + Math.min(slope, (100 - lit) / room) * (l - median);
        }
        // Scaling a light photo's shade onto a dark colour leaves a few levels of lightness, and
        // folds, seams and sheen vanish into a flat cut-out: keep at least a share of the shade.
        // Only dark colours need it (full share up to L 20, none from L 40): mid tones keep enough.
        double share = MIN_SHADE * Math.max(0, Math.min(1, (40 - target) / 20));
        double kept = lit + share * (l - median);
        if (Math.abs(kept - lit) > Math.abs(out - lit)) out = kept;
        return Math.max(0, Math.min(100, out));
    }

    /** Lightness (Lab) of the lit side of a very dark product. */
    static final double DARK_LIT = 20;
    /** Share of the photo's own light and shade a recoloured product always keeps. */
    static final double MIN_SHADE = 0.55;

    private static double medianLightness(BufferedImage photo, BufferedImage mask) {
        int[] hist = new int[101];
        int n = 0;
        for (int y = 0; y < photo.getHeight(); y += 2) {
            for (int x = 0; x < photo.getWidth(); x += 2) {
                if (mask.getRaster().getSample(x, y, 0) < 200) continue;
                hist[(int) Math.round(Math.max(0, Math.min(100, lab(photo.getRGB(x, y))[0])))]++;
                n++;
            }
        }
        if (n == 0) return 50;
        int half = n / 2, acc = 0;
        for (int i = 0; i <= 100; i++) {
            acc += hist[i];
            if (acc > half) return Math.max(1, i);
        }
        return 50;
    }

    /** True when the colour is a strong magenta (red and blue well above green, both high). */
    static boolean magenta(int rgb) {
        int r = rgb >> 16 & 0xff, g = rgb >> 8 & 0xff, b = rgb & 0xff;
        return r > 120 && b > 100 && r - g > 70 && b - g > 50 && Math.abs(r - b) < 110;
    }

    // ------------------------------------------------------------ cleanup

    /** Keeps the biggest connected region, fills its holes, and smooths its edge. */
    static boolean[] clean(boolean[] on, int w, int h) {
        boolean[] closed = dilate(erode(dilate(on, w, h, 2), w, h, 2), w, h, 0);
        boolean[] biggest = largest(closed, w, h);
        return fillHoles(biggest, w, h);
    }

    private static boolean[] largest(boolean[] on, int w, int h) {
        int[] label = new int[w * h];
        int best = 0, bestSize = 0, next = 1;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int s = 0; s < on.length; s++) {
            if (!on[s] || label[s] != 0) continue;
            int id = next++, size = 0;
            label[s] = id;
            q.add(s);
            while (!q.isEmpty()) {
                int i = q.poll();
                size++;
                int x = i % w, y = i / w;
                if (x > 0 && on[i - 1] && label[i - 1] == 0) { label[i - 1] = id; q.add(i - 1); }
                if (x < w - 1 && on[i + 1] && label[i + 1] == 0) { label[i + 1] = id; q.add(i + 1); }
                if (y > 0 && on[i - w] && label[i - w] == 0) { label[i - w] = id; q.add(i - w); }
                if (y < h - 1 && on[i + w] && label[i + w] == 0) { label[i + w] = id; q.add(i + w); }
            }
            if (size > bestSize) { bestSize = size; best = id; }
        }
        boolean[] out = new boolean[on.length];
        if (best == 0) return out;
        for (int i = 0; i < on.length; i++) out[i] = label[i] == best;
        return out;
    }

    /** Off pixels that the outside cannot reach are holes (a logo-sized gap in the mask): fill them. */
    private static boolean[] fillHoles(boolean[] on, int w, int h) {
        boolean[] outside = new boolean[on.length];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int x = 0; x < w; x++) { seed(on, outside, q, x); seed(on, outside, q, (h - 1) * w + x); }
        for (int y = 0; y < h; y++) { seed(on, outside, q, y * w); seed(on, outside, q, y * w + w - 1); }
        while (!q.isEmpty()) {
            int i = q.poll();
            int x = i % w, y = i / w;
            if (x > 0) seed(on, outside, q, i - 1);
            if (x < w - 1) seed(on, outside, q, i + 1);
            if (y > 0) seed(on, outside, q, i - w);
            if (y < h - 1) seed(on, outside, q, i + w);
        }
        boolean[] out = new boolean[on.length];
        for (int i = 0; i < on.length; i++) out[i] = on[i] || !outside[i];
        return out;
    }

    private static void seed(boolean[] on, boolean[] outside, ArrayDeque<Integer> q, int i) {
        if (!on[i] && !outside[i]) { outside[i] = true; q.add(i); }
    }

    private static boolean[] dilate(boolean[] on, int w, int h, int r) {
        if (r == 0) return on;
        boolean[] rows = new boolean[on.length];
        for (int y = 0; y < h; y++) {
            int run = -1;
            for (int x = 0; x < w; x++) if (on[y * w + x]) run = x; else if (run >= 0 && x - run <= r) rows[y * w + x] = true;
            run = -1;
            for (int x = w - 1; x >= 0; x--) if (on[y * w + x]) run = x; else if (run >= 0 && run - x <= r) rows[y * w + x] = true;
            for (int x = 0; x < w; x++) rows[y * w + x] |= on[y * w + x];
        }
        boolean[] out = new boolean[on.length];
        for (int x = 0; x < w; x++) {
            int run = -1;
            for (int y = 0; y < h; y++) if (rows[y * w + x]) run = y; else if (run >= 0 && y - run <= r) out[y * w + x] = true;
            run = -1;
            for (int y = h - 1; y >= 0; y--) if (rows[y * w + x]) run = y; else if (run >= 0 && run - y <= r) out[y * w + x] = true;
            for (int y = 0; y < h; y++) out[y * w + x] |= rows[y * w + x];
        }
        return out;
    }

    private static boolean[] erode(boolean[] on, int w, int h, int r) {
        boolean[] inv = new boolean[on.length];
        for (int i = 0; i < on.length; i++) inv[i] = !on[i];
        boolean[] grown = dilate(inv, w, h, r);
        boolean[] out = new boolean[on.length];
        for (int i = 0; i < on.length; i++) out[i] = !grown[i];
        return out;
    }

    /** A grey mask with an edge feathered over a couple of pixels. */
    private static BufferedImage finish(boolean[] on, int w, int h) {
        int r = Math.max(1, Math.round(Math.max(w, h) / 900f));
        int[] v = new int[on.length];
        for (int i = 0; i < on.length; i++) v[i] = on[i] ? 255 : 0;
        int[] blurred = boxBlur(boxBlur(v, w, h, r, true), w, h, r, false);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) out.getRaster().setSample(x, y, 0, blurred[y * w + x]);
        return out;
    }

    private static int[] boxBlur(int[] in, int w, int h, int r, boolean horizontal) {
        int[] out = new int[in.length];
        int lines = horizontal ? h : w, len = horizontal ? w : h;
        for (int line = 0; line < lines; line++) {
            long sum = 0;
            int count = 0;
            for (int k = -r; k <= r; k++) if (k >= 0 && k < len) { sum += in[idx(line, k, w, horizontal)]; count++; }
            for (int k = 0; k < len; k++) {
                out[idx(line, k, w, horizontal)] = (int) (sum / count);
                int drop = k - r, add = k + r + 1;
                if (drop >= 0) { sum -= in[idx(line, drop, w, horizontal)]; count--; }
                if (add < len) { sum += in[idx(line, add, w, horizontal)]; count++; }
            }
        }
        return out;
    }

    private static int idx(int line, int k, int w, boolean horizontal) {
        return horizontal ? line * w + k : k * w + line;
    }

    // ------------------------------------------------------------ colour maths

    private static BufferedImage scaled(BufferedImage in, int w, int h) {
        if (in.getWidth() == w && in.getHeight() == h) return in;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(in, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static double[] average(double[][] lab, int w, int h, int sx, int sy) {
        double[] s = new double[3];
        int n = 0;
        for (int y = Math.max(0, sy - 2); y <= Math.min(h - 1, sy + 2); y++) {
            for (int x = Math.max(0, sx - 2); x <= Math.min(w - 1, sx + 2); x++) {
                double[] p = lab[y * w + x];
                s[0] += p[0]; s[1] += p[1]; s[2] += p[2];
                n++;
            }
        }
        return new double[]{s[0] / n, s[1] / n, s[2] / n};
    }

    private static double distance(double[] a, double[] b, double lightnessWeight) {
        double dl = (a[0] - b[0]) * lightnessWeight, da = a[1] - b[1], db = a[2] - b[2];
        return Math.sqrt(dl * dl + da * da + db * db);
    }

    private static int mix(int from, int to, double t) {
        int r = (int) Math.round((from >> 16 & 0xff) * (1 - t) + (to >> 16 & 0xff) * t);
        int g = (int) Math.round((from >> 8 & 0xff) * (1 - t) + (to >> 8 & 0xff) * t);
        int b = (int) Math.round((from & 0xff) * (1 - t) + (to & 0xff) * t);
        return (r << 16) | (g << 8) | b;
    }

    static double[] lab(int rgb) {
        double r = lin((rgb >> 16 & 0xff) / 255.0), g = lin((rgb >> 8 & 0xff) / 255.0), b = lin((rgb & 0xff) / 255.0);
        double x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047;
        double y = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        double z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883;
        double fx = f(x), fy = f(y), fz = f(z);
        return new double[]{116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)};
    }

    static int rgb(double[] lab) {
        double fy = (lab[0] + 16) / 116, fx = fy + lab[1] / 500, fz = fy - lab[2] / 200;
        double x = finv(fx) * 0.95047, y = finv(fy), z = finv(fz) * 1.08883;
        double r = 3.2406 * x - 1.5372 * y - 0.4986 * z;
        double g = -0.9689 * x + 1.8758 * y + 0.0415 * z;
        double b = 0.0557 * x - 0.2040 * y + 1.0570 * z;
        return (channel(r) << 16) | (channel(g) << 8) | channel(b);
    }

    private static double lin(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static int channel(double c) {
        double s = c <= 0.0031308 ? 12.92 * c : 1.055 * Math.pow(Math.max(0, c), 1 / 2.4) - 0.055;
        return (int) Math.round(Math.max(0, Math.min(1, s)) * 255);
    }

    private static double f(double t) {
        return t > 216.0 / 24389 ? Math.cbrt(t) : (24389.0 / 27 * t + 16) / 116;
    }

    private static double finv(double t) {
        double c = t * t * t;
        return c > 216.0 / 24389 ? c : (116 * t - 16) / (24389.0 / 27);
    }

    /** Relative luminance of a colour, 0-1, for picking a design that shows on it. */
    public static double luminance(Color c) {
        return 0.2126 * lin(c.getRed() / 255.0) + 0.7152 * lin(c.getGreen() / 255.0) + 0.0722 * lin(c.getBlue() / 255.0);
    }
}
