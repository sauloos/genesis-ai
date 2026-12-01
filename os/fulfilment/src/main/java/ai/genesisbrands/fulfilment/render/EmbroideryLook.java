package ai.genesisbrands.fulfilment.render;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Makes a design look embroidered, for mockups of products that are delivered embroidered: the
 * client should see what the stitched result will be like, not a print.
 * <ol>
 *   <li>Coverage becomes all or nothing (thread has no half transparency). A design without
 *       transparency loses its background colour (sampled at the corners).</li>
 *   <li>Detail finer than a satin stitch can hold (about 1/115 of the design's width) is dropped.</li>
 *   <li>Colours are reduced to at most {@code threads} thread colours.</li>
 *   <li>Each colour region gets satin stitches: fine directional ridges with thread sheen,
 *       alternating direction between colours, plus a slight raised edge and a soft shadow.</li>
 * </ol>
 * The result is opaque thread laid over the product, so it is composited with normal blending.
 */
public final class EmbroideryLook {

    /** Thread colours when a template does not say. */
    public static final int DEFAULT_THREADS = 6;
    /** Working size: embroidery is coarse, and this keeps the effect fast. */
    static final int MAX_SIDE = 900;

    private EmbroideryLook() {}

    public static BufferedImage apply(BufferedImage design, int threads) {
        BufferedImage src = shrink(toArgb(design), MAX_SIDE);
        int w = src.getWidth(), h = src.getHeight();
        int[] px = src.getRGB(0, 0, w, h, null, 0, w);

        boolean[] on = coverage(px, w, h);
        int r = Math.max(1, Math.round(Math.max(w, h) / 230f)); // half the finest satin column (~1 mm on a 110 mm cap front)
        on = dilate(erode(on, w, h, r), w, h, r);

        int[] palette = palette(px, on, Math.max(1, Math.min(12, threads)));
        int[] region = new int[w * h];
        for (int i = 0; i < px.length; i++) region[i] = on[i] ? nearest(palette, px[i]) : -1;

        int[] out = new int[w * h];
        double period = Math.max(3.0, Math.max(w, h) / 160.0); // stitch spacing in pixels
        Random noise = new Random(7);
        double[] jitter = new double[512];
        for (int i = 0; i < jitter.length; i++) jitter[i] = noise.nextDouble();
        int shadow = Math.max(1, Math.round(Math.max(w, h) / 300f));

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int k = region[i];
                if (k < 0) {
                    // A soft shadow below and to the right of the stitching: it sits on top of the fabric.
                    int sx = x - shadow, sy = y - shadow;
                    if (sx >= 0 && sy >= 0 && region[sy * w + sx] >= 0) out[i] = 0x55000000;
                    continue;
                }
                // Satin stitches run diagonally; neighbouring colours alternate direction.
                boolean forward = (k & 1) == 0;
                double along = forward ? (x + y) : (x - y);
                double across = forward ? (x - y) : (x + y);
                double phase = along / period;
                double ridge = 0.5 - 0.5 * Math.cos(2 * Math.PI * phase); // 0 in the groove, 1 on the thread
                // Stitches have a length: break the ridges every few periods, offset per row.
                int row = (int) Math.floor(phase);
                double len = across / (period * 4.5) + jitter[Math.floorMod(row, jitter.length)];
                double gap = Math.abs(len - Math.rint(len)) < 0.06 ? 0.75 : 1.0;
                double edge = edgeShade(region, w, h, x, y, k, r + 1);
                double f = (0.74 + 0.26 * ridge) * gap * Math.min(1.0, edge);
                // Thread catches the light on top of each ridge: a little white, so saturated colours show it too.
                double gloss = 0.16 * Math.pow(ridge, 6) * gap * Math.max(edge, 0.9);
                out[i] = 0xFF000000 | mix(shade(palette[k], f), 0xFFFFFF, gloss);
            }
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, w, h, out, 0, w);
        return img;
    }

    /** Darker at a region's edge (the stitches dip into the fabric), brightest just inside it. */
    private static double edgeShade(int[] region, int w, int h, int x, int y, int k, int reach) {
        int d = reach + 1;
        for (int s = 1; s <= reach && d > reach; s++) {
            if (differs(region, w, h, x - s, y, k) || differs(region, w, h, x + s, y, k)
                || differs(region, w, h, x, y - s, k) || differs(region, w, h, x, y + s, k)) d = s;
        }
        if (d > reach) return 1.0;
        boolean litSide = differs(region, w, h, x - d, y, k) || differs(region, w, h, x, y - d, k);
        double t = (double) d / (reach + 1);
        return litSide ? 0.9 + 0.2 * t : 0.72 + 0.28 * t;
    }

    private static boolean differs(int[] region, int w, int h, int x, int y, int k) {
        return x < 0 || y < 0 || x >= w || y >= h || region[y * w + x] != k;
    }

    /** Thread covers a pixel or not. Opaque designs lose their background, judged from the corners. */
    static boolean[] coverage(int[] px, int w, int h) {
        boolean[] on = new boolean[px.length];
        boolean transparent = false;
        for (int p : px) if ((p >>> 24) < 250) { transparent = true; break; }
        if (transparent) {
            for (int i = 0; i < px.length; i++) on[i] = (px[i] >>> 24) >= 128;
            return on;
        }
        int bg = px[0];
        int[] corners = {px[0], px[w - 1], px[(h - 1) * w], px[h * w - 1]};
        int agree = 0;
        for (int c : corners) if (distance(c, bg) < 40) agree++;
        for (int i = 0; i < px.length; i++) on[i] = agree < 3 || distance(px[i], bg) >= 40;
        return on;
    }

    static boolean[] erode(boolean[] m, int w, int h, int r) {
        return morph(m, w, h, r, true);
    }

    static boolean[] dilate(boolean[] m, int w, int h, int r) {
        return morph(m, w, h, r, false);
    }

    /** Square structuring element, separable: rows, then columns. */
    private static boolean[] morph(boolean[] m, int w, int h, int r, boolean erode) {
        boolean[] tmp = new boolean[m.length];
        boolean[] out = new boolean[m.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean v = erode;
                for (int d = -r; d <= r; d++) {
                    int xx = x + d;
                    boolean s = xx >= 0 && xx < w && m[y * w + xx];
                    if (erode ? !s : s) { v = !erode; break; }
                }
                tmp[y * w + x] = v;
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean v = erode;
                for (int d = -r; d <= r; d++) {
                    int yy = y + d;
                    boolean s = yy >= 0 && yy < h && tmp[yy * w + x];
                    if (erode ? !s : s) { v = !erode; break; }
                }
                out[y * w + x] = v;
            }
        }
        return out;
    }

    /** Up to {@code k} thread colours: k-means over a sample of the covered pixels. */
    static int[] palette(int[] px, boolean[] on, int k) {
        List<Integer> sample = new ArrayList<>();
        int covered = 0;
        for (boolean b : on) if (b) covered++;
        if (covered == 0) return new int[] {0x000000};
        int step = Math.max(1, covered / 6000);
        int seen = 0;
        for (int i = 0; i < px.length; i++) {
            if (on[i] && seen++ % step == 0) sample.add(px[i] & 0xFFFFFF);
        }
        // Start from the most different colours (farthest-point), so small accent colours survive.
        List<Integer> centres = new ArrayList<>();
        centres.add(sample.get(0));
        while (centres.size() < k) {
            int best = -1, far = -1;
            for (int c : sample) {
                int d = Integer.MAX_VALUE;
                for (int m : centres) d = Math.min(d, distance(c, m));
                if (d > far) { far = d; best = c; }
            }
            if (far < 24) break; // the design has fewer distinct colours than threads
            centres.add(best);
        }
        int[] pal = centres.stream().mapToInt(Integer::intValue).toArray();
        for (int iter = 0; iter < 8; iter++) {
            long[][] sum = new long[pal.length][4];
            for (int c : sample) {
                int j = nearest(pal, c);
                sum[j][0] += (c >> 16) & 255; sum[j][1] += (c >> 8) & 255; sum[j][2] += c & 255; sum[j][3]++;
            }
            for (int j = 0; j < pal.length; j++) {
                if (sum[j][3] == 0) continue;
                pal[j] = (int) (sum[j][0] / sum[j][3]) << 16 | (int) (sum[j][1] / sum[j][3]) << 8 | (int) (sum[j][2] / sum[j][3]);
            }
        }
        return pal;
    }

    static int nearest(int[] pal, int c) {
        int best = 0, d = Integer.MAX_VALUE;
        for (int j = 0; j < pal.length; j++) {
            int dj = distance(pal[j], c);
            if (dj < d) { d = dj; best = j; }
        }
        return best;
    }

    /** Rough perceptual RGB distance (weighted Euclidean), 0..~765. */
    static int distance(int a, int b) {
        int dr = ((a >> 16) & 255) - ((b >> 16) & 255);
        int dg = ((a >> 8) & 255) - ((b >> 8) & 255);
        int db = (a & 255) - (b & 255);
        return (int) Math.sqrt(2 * dr * dr + 4 * dg * dg + 3 * db * db);
    }

    private static int shade(int rgb, double f) {
        int r = clamp(((rgb >> 16) & 255) * f), g = clamp(((rgb >> 8) & 255) * f), b = clamp((rgb & 255) * f);
        return r << 16 | g << 8 | b;
    }

    private static int mix(int a, int b, double t) {
        int r = clamp(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = clamp(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = clamp((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }

    private static int clamp(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }

    private static BufferedImage toArgb(BufferedImage in) {
        if (in.getType() == BufferedImage.TYPE_INT_ARGB) return in;
        BufferedImage out = new BufferedImage(in.getWidth(), in.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(in, 0, 0, null);
        g.dispose();
        return out;
    }

    private static BufferedImage shrink(BufferedImage in, int max) {
        int w = in.getWidth(), h = in.getHeight();
        if (Math.max(w, h) <= max) return in;
        double s = (double) max / Math.max(w, h);
        int nw = Math.max(1, (int) Math.round(w * s)), nh = Math.max(1, (int) Math.round(h * s));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(in, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }
}
