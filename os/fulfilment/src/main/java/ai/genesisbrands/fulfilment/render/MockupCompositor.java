package ai.genesisbrands.fulfilment.render;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Composites a rendered design onto a product photo's print area (Java2D, no browser).
 * <p>
 * The print area is in base-image pixels: a rectangle, or four corners (top-left, top-right,
 * bottom-right, bottom-left) for a surface photographed at an angle, where the design is warped
 * in perspective onto the quad. The transform fits the design into the area ({@code contain},
 * the default, or {@code cover}, clipped to the area), rotates it about the area's centre (a
 * rectangle only; corners already say how the surface turns), and applies an opacity;
 * {@code multiply} blending lets fabric folds and shading show through.
 */
public final class MockupCompositor {

    private MockupCompositor() {}

    /**
     * A print area on the base image, in its pixels. {@code corners}, when present, is 8 numbers:
     * x,y of the top-left, top-right, bottom-right and bottom-left corners. {@code bends}, only
     * with corners, is 8 numbers: the point halfway along the top, right, bottom and left edges
     * that each edge bows through, for a curved surface (a cap's front panel, a mug's side).
     */
    public record Area(double x, double y, double w, double h, double[] corners, double[] bends) {
        public Area(double x, double y, double w, double h) {
            this(x, y, w, h, null, null);
        }

        public Area(double x, double y, double w, double h, double[] corners) {
            this(x, y, w, h, corners, null);
        }

        public boolean quad() {
            return corners != null && corners.length == 8;
        }

        public boolean curved() {
            return quad() && bends != null && bends.length == 8;
        }

        /**
         * Reads {@code {x, y, w, h, corners?: [[x,y] ×4], bends?: [[x,y] ×4]}}; the shape's
         * bounding box fills x/y/w/h when they are missing.
         */
        public static Area from(Map<?, ?> m) {
            double[] c = points(m.get("corners"));
            double[] b = c == null ? null : points(m.get("bends"));
            double x = num(m, "x"), y = num(m, "y"), w = num(m, "w"), h = num(m, "h");
            if (c != null && (b != null || w <= 0 || h <= 0)) {
                double[] bb = bounds(c, b);
                x = bb[0]; y = bb[1]; w = bb[2]; h = bb[3];
            }
            return new Area(x, y, w, h, c, b);
        }

        /** Four [x,y] pairs as 8 numbers, or null when the value is not exactly that. */
        static double[] points(Object v) {
            if (!(v instanceof List<?> pts) || pts.size() != 4) return null;
            double[] c = new double[8];
            for (int i = 0; i < 4; i++) {
                if (!(pts.get(i) instanceof List<?> p) || p.size() != 2
                    || !(p.get(0) instanceof Number px) || !(p.get(1) instanceof Number py)) {
                    return null;
                }
                c[i * 2] = px.doubleValue();
                c[i * 2 + 1] = py.doubleValue();
            }
            return c;
        }

        /** The bounding box {x, y, w, h} of the shape, sampling its edges when they bend. */
        public static double[] bounds(double[] corners, double[] bends) {
            double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            for (int i = 0; i < 4; i++) {
                minX = Math.min(minX, corners[i * 2]); maxX = Math.max(maxX, corners[i * 2]);
                minY = Math.min(minY, corners[i * 2 + 1]); maxY = Math.max(maxY, corners[i * 2 + 1]);
            }
            if (bends == null) return new double[]{minX, minY, maxX - minX, maxY - minY};
            Surface s = new Surface(corners, bends);
            for (int i = 0; i <= 24; i++) {
                double t = i / 24.0;
                for (double[] uv : new double[][]{{t, 0}, {1, t}, {t, 1}, {0, t}}) {
                    double[] p = s.at(uv[0], uv[1]);
                    minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]);
                    minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]);
                }
            }
            return new double[]{minX, minY, maxX - minX, maxY - minY};
        }

        private static double num(Map<?, ?> m, String k) {
            return m.get(k) instanceof Number n ? n.doubleValue() : 0;
        }
    }

    /**
     * How the design sits in the area.
     *
     * @param fit     {@code contain}, {@code cover} or {@code fill} (a whole sheet: the design's
     *                corners on the area's corners)
     * @param rotate  degrees clockwise
     * @param opacity 0 to 1
     * @param blend   {@code normal}, {@code multiply} or {@code light} (the print keeps its own
     *                colours where the photo's surface is lit evenly and darkens where the photo's
     *                surface is in shadow: a book's groove, a fold, a rounded edge)
     * @param mode    {@code place} (the default: the design sits on the print area) or {@code wrap}
     *                (all-over print: the design covers the whole product, clipped to the photo's
     *                product mask, so a tablecloth's print runs over its drape; the print area
     *                then marks the whole product's extent) or {@code spread} (an open book: the
     *                area is the two facing pages, and a multi-page design shows two inside pages
     *                side by side there instead of its cover; it composites like {@code place}) or
     *                {@code back} (a book seen from behind: a multi-page design shows its last page,
     *                the back cover, there; it composites like {@code place})
     */
    public record Transform(String fit, double rotate, double opacity, String blend, String mode) {
        public static final String PLACE = "place";
        public static final String WRAP = "wrap";
        public static final String SPREAD = "spread";
        public static final String BACK = "back";
        public static final Transform DEFAULT = new Transform("contain", 0, 1, "normal", PLACE);

        public Transform {
            mode = WRAP.equalsIgnoreCase(mode) ? WRAP : SPREAD.equalsIgnoreCase(mode) ? SPREAD
                : BACK.equalsIgnoreCase(mode) ? BACK : PLACE;
        }

        /** True for an open-book photo that shows two inside pages. */
        public boolean spread() {
            return SPREAD.equals(mode);
        }

        /** True for a back-cover photo that shows the design's last page. */
        public boolean back() {
            return BACK.equals(mode);
        }

        public Transform(String fit, double rotate, double opacity, String blend) {
            this(fit, rotate, opacity, blend, PLACE);
        }

        public boolean wrap() {
            return WRAP.equals(mode);
        }

        /** The same placement with another opacity and blend. */
        public Transform with(double newOpacity, String newBlend) {
            return new Transform(fit, rotate, newOpacity, newBlend, mode);
        }
    }

    /** The fit for a whole printed sheet: the design's corners go to the area's corners. */
    public static final String FILL = "fill";

    /** The placed rectangle for a design of {@code dw × dh} in an area (before rotation). */
    static double[] place(double dw, double dh, Area a, String fit) {
        return place(dw, dh, a.x(), a.y(), a.w(), a.h(), fit);
    }

    private static double[] place(double dw, double dh, double ax, double ay, double aw, double ah, String fit) {
        // fill: the area is the printed sheet itself (its corners are the paper's corners), so the
        // design's edges go to its edges; a perspective view foreshortens the sheet, so its
        // average width and height are not the paper's real proportions.
        if (FILL.equalsIgnoreCase(fit)) return new double[]{ax, ay, aw, ah};
        double sx = aw / dw;
        double sy = ah / dh;
        double s = "cover".equalsIgnoreCase(fit) ? Math.max(sx, sy) : Math.min(sx, sy);
        double w = dw * s;
        double h = dh * s;
        return new double[]{ax + (aw - w) / 2, ay + (ah - h) / 2, w, h};
    }

    /** Composites and returns PNG bytes. */
    public static byte[] composite(byte[] basePng, byte[] designPng, Area area, Transform t) {
        return encode(composite(read(basePng), read(designPng), area, t), "png");
    }

    public static BufferedImage read(byte[] bytes) {
        try {
            BufferedImage img = bytes == null ? null : ImageIO.read(new ByteArrayInputStream(bytes));
            if (img == null) throw new IllegalArgumentException("Mockup images could not be decoded");
            return img;
        } catch (IOException e) {
            throw new IllegalArgumentException("Mockup images could not be decoded", e);
        }
    }

    public static BufferedImage composite(BufferedImage base, BufferedImage design, Area area, Transform t) {
        return composite(base, design, area, t, null, false);
    }

    /**
     * As above. {@code mask} (the photo's product mask, grey, 255 on the product; may be null) clips
     * an all-over print ({@link Transform#wrap()}) to the product. {@code circle} clips the design
     * to the ellipse inscribed in the print area (a round label or key chain), so square artwork
     * never spills past the round edge.
     */
    public static BufferedImage composite(BufferedImage base, BufferedImage design, Area area, Transform t,
                                          BufferedImage mask, boolean circle) {
        return composite(base, design, area, t, mask, circle, null);
    }

    /**
     * The light a {@link #LIGHT} blend takes: the bare {@code photo} whose shade it reads (so pieces
     * laid one after another are each lit by the photo, not by the piece under them) and the evenly
     * lit brightness {@code level} (1..255) that shade is measured against, shared by every piece on
     * one surface.
     */
    public record Light(BufferedImage photo, int level) {}

    /** As above, lit by {@code light} (null: by the base, measured under this layer). */
    public static BufferedImage composite(BufferedImage base, BufferedImage design, Area area, Transform t,
                                          BufferedImage mask, boolean circle, Light light) {
        Transform tr = t == null ? Transform.DEFAULT : t;
        BufferedImage out = new BufferedImage(base.getWidth(), base.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(base, 0, 0, null);

        // Draw the design onto its own layer, then blend that layer into the base.
        BufferedImage layer = tr.wrap() ? wrapAll(design, area, tr, mask, base.getWidth(), base.getHeight())
            : area.quad() ? warp(design, area, tr.fit(), base.getWidth(), base.getHeight(), circle)
            : flat(design, area, tr, base.getWidth(), base.getHeight(), circle);

        float alpha = (float) Math.max(0, Math.min(1, tr.opacity()));
        if ("multiply".equalsIgnoreCase(tr.blend())) {
            multiply(out, layer, alpha);
        } else if (LIGHT.equalsIgnoreCase(tr.blend())) {
            light(out, layer, alpha, light);
        } else {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
            g.drawImage(layer, 0, 0, null);
        }
        g.dispose();
        return out;
    }

    private static BufferedImage flat(BufferedImage design, Area area, Transform tr, int bw, int bh, boolean circle) {
        BufferedImage layer = new BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D lg = layer.createGraphics();
        lg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        lg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        lg.clip(circle ? new java.awt.geom.Ellipse2D.Double(area.x(), area.y(), area.w(), area.h())
            : new java.awt.geom.Rectangle2D.Double(area.x(), area.y(), area.w(), area.h()));
        double[] r = place(design.getWidth(), design.getHeight(), area, tr.fit());
        AffineTransform at = new AffineTransform();
        at.rotate(Math.toRadians(tr.rotate()), area.x() + area.w() / 2, area.y() + area.h() / 2);
        at.translate(r[0], r[1]);
        at.scale(r[2] / design.getWidth(), r[3] / design.getHeight());
        lg.drawImage(design, at, null);
        lg.dispose();
        return layer;
    }

    /**
     * The surface a quad or curved area describes: {@link #at} maps (u, v) in the unit square to
     * photo pixels. Its base is the corners' homography (perspective). Each bent edge adds a
     * parabolic bulge that is zero at the corners and passes through the edge's bend point at
     * its middle, and the four bulges are blended across the surface (a Coons patch of edge
     * displacements), so with no bends it is exactly the homography.
     */
    static final class Surface {
        private final double[] h;
        private final double[] inv;
        /** Bulge vectors at each edge's middle: top, right, bottom, left (x, y each). */
        private final double[] d = new double[8];

        Surface(double[] corners, double[] bends) {
            h = squareToQuad(corners);
            inv = invert(h);
            if (bends != null) {
                double[][] mids = {{0.5, 0}, {1, 0.5}, {0.5, 1}, {0, 0.5}};
                for (int i = 0; i < 4; i++) {
                    double[] m = project(mids[i][0], mids[i][1]);
                    d[i * 2] = bends[i * 2] - m[0];
                    d[i * 2 + 1] = bends[i * 2 + 1] - m[1];
                }
            }
        }

        private double[] project(double u, double v) {
            double den = h[6] * u + h[7] * v + h[8];
            return new double[]{(h[0] * u + h[1] * v + h[2]) / den, (h[3] * u + h[4] * v + h[5]) / den};
        }

        double[] at(double u, double v) {
            double[] p = project(u, v);
            double bu = 4 * u * (1 - u), bv = 4 * v * (1 - v);
            double wt = (1 - v) * bu, wr = u * bv, wb = v * bu, wl = (1 - u) * bv;
            p[0] += wt * d[0] + wr * d[2] + wb * d[4] + wl * d[6];
            p[1] += wt * d[1] + wr * d[3] + wb * d[5] + wl * d[7];
            return p;
        }

        /** (u, v) for a photo pixel by Newton's method from the homography's answer; null when it does not settle. */
        double[] uv(double x, double y, double[] guess) {
            double u, v;
            if (guess != null) {
                u = guess[0];
                v = guess[1];
            } else {
                double den = inv[6] * x + inv[7] * y + inv[8];
                if (den == 0) return null;
                u = (inv[0] * x + inv[1] * y + inv[2]) / den;
                v = (inv[3] * x + inv[4] * y + inv[5]) / den;
            }
            final double e = 1e-4;
            for (int i = 0; i < 12; i++) {
                double[] p = at(u, v);
                double fx = p[0] - x, fy = p[1] - y;
                if (fx * fx + fy * fy < 1e-4) return new double[]{u, v};
                double[] pu = at(u + e, v), pv = at(u, v + e);
                double a = (pu[0] - p[0]) / e, b = (pv[0] - p[0]) / e;
                double c = (pu[1] - p[1]) / e, dd = (pv[1] - p[1]) / e;
                double det = a * dd - b * c;
                if (Math.abs(det) < 1e-12) return null;
                u -= (dd * fx - b * fy) / det;
                v -= (-c * fx + a * fy) / det;
                if (Math.abs(u) > 4 || Math.abs(v) > 4) return null;
            }
            double[] p = at(u, v);
            return Math.hypot(p[0] - x, p[1] - y) < 0.5 ? new double[]{u, v} : null;
        }

        /** Average length of the opposite edges, following their bends. */
        double[] size() {
            return new double[]{(length(true, 0) + length(true, 1)) / 2, (length(false, 0) + length(false, 1)) / 2};
        }

        private double length(boolean horizontal, double fixed) {
            double len = 0;
            double[] prev = horizontal ? at(0, fixed) : at(fixed, 0);
            for (int i = 1; i <= 32; i++) {
                double t = i / 32.0;
                double[] p = horizontal ? at(t, fixed) : at(fixed, t);
                len += Math.hypot(p[0] - prev[0], p[1] - prev[1]);
                prev = p;
            }
            return len;
        }
    }

    /**
     * Warps the design onto the area's surface. The design is first fitted into a flat rectangle
     * the surface's average width and height (so it keeps its proportions), then each pixel of
     * the surface's bounding box is mapped back to (u, v) and sampled bilinearly; points outside
     * the design are transparent, which also softens its edges.
     */
    private static BufferedImage warp(BufferedImage design, Area area, String fit, int bw, int bh, boolean circle) {
        Surface s = new Surface(area.corners(), area.curved() ? area.bends() : null);
        double[] size = s.size();
        double vw = size[0], vh = size[1];
        BufferedImage layer = new BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB);
        if (vw < 1 || vh < 1) return layer;
        double[] r = place(design.getWidth(), design.getHeight(), 0, 0, vw, vh, fit);
        double[] box = Area.bounds(area.corners(), area.curved() ? area.bends() : null);
        int x0 = clamp((int) Math.floor(box[0]), 0, bw - 1), x1 = clamp((int) Math.ceil(box[0] + box[2]), 0, bw - 1);
        int y0 = clamp((int) Math.floor(box[1]), 0, bh - 1), y1 = clamp((int) Math.ceil(box[1] + box[3]), 0, bh - 1);
        double sx = design.getWidth() / r[2], sy = design.getHeight() / r[3];
        boolean curved = area.curved();
        for (int py = y0; py <= y1; py++) {
            double[] last = null;
            for (int px = x0; px <= x1; px++) {
                double[] uv = s.uv(px + 0.5, py + 0.5, null);
                if (curved && uv == null && last != null) uv = s.uv(px + 0.5, py + 0.5, last);
                last = uv;
                if (uv == null) continue;
                double u = uv[0], v = uv[1];
                if (u < 0 || u > 1 || v < 0 || v > 1) continue;
                if (circle && (u - 0.5) * (u - 0.5) + (v - 0.5) * (v - 0.5) > 0.25) continue;
                double dx = (u * vw - r[0]) * sx - 0.5;
                double dy = (v * vh - r[1]) * sy - 0.5;
                int argb = sample(design, dx, dy);
                if ((argb >>> 24) != 0) layer.setRGB(px, py, argb);
            }
        }
        return layer;
    }

    /**
     * An all-over print: the design covers the print area (the product's whole extent; a quad warps
     * in perspective and carries on past its edges, a box may rotate), and only the product shows
     * it, through {@code mask}'s coverage. Without a mask the area itself is the product. The
     * design is fitted {@code cover}, so no part of the product is bare; beyond the design's
     * edge its border pixels carry on.
     */
    private static BufferedImage wrapAll(BufferedImage design, Area area, Transform tr, BufferedImage mask, int bw, int bh) {
        BufferedImage layer = new BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB);
        boolean useMask = mask != null && mask.getWidth() == bw && mask.getHeight() == bh;
        Surface s = area.quad() ? new Surface(area.corners(), area.curved() ? area.bends() : null) : null;
        double vw, vh;
        if (s != null) {
            double[] size = s.size();
            vw = size[0];
            vh = size[1];
        } else {
            vw = area.w();
            vh = area.h();
        }
        if (vw < 1 || vh < 1) return layer;
        double[] r = place(design.getWidth(), design.getHeight(), 0, 0, vw, vh, "cover");
        double sx = design.getWidth() / r[2], sy = design.getHeight() / r[3];
        AffineTransform inv = null;
        if (s == null) {
            try {
                inv = AffineTransform.getRotateInstance(Math.toRadians(tr.rotate()), area.x() + area.w() / 2, area.y() + area.h() / 2)
                    .createInverse();
            } catch (java.awt.geom.NoninvertibleTransformException e) {
                return layer;
            }
        }
        double[] pt = new double[2];
        double[] last = null;
        for (int py = 0; py < bh; py++) {
            for (int px = 0; px < bw; px++) {
                double cov;
                if (useMask) {
                    cov = ((mask.getRGB(px, py) >> 16) & 0xff) / 255.0;
                    if (cov <= 0.004) continue;
                } else {
                    cov = 1;
                }
                double u, v;
                if (s != null) {
                    double[] uv = s.uv(px + 0.5, py + 0.5, area.curved() ? last : null);
                    if (uv == null) continue;
                    last = uv;
                    u = uv[0];
                    v = uv[1];
                    if (!useMask && (u < 0 || u > 1 || v < 0 || v > 1)) continue;
                    pt[0] = u * vw;
                    pt[1] = v * vh;
                } else {
                    pt[0] = px + 0.5;
                    pt[1] = py + 0.5;
                    inv.transform(pt, 0, pt, 0, 1);
                    pt[0] -= area.x();
                    pt[1] -= area.y();
                    if (!useMask && (pt[0] < 0 || pt[0] > vw || pt[1] < 0 || pt[1] > vh)) continue;
                }
                double dx = (pt[0] - r[0]) * sx - 0.5;
                double dy = (pt[1] - r[1]) * sy - 0.5;
                dx = Math.max(0, Math.min(design.getWidth() - 1, dx));
                dy = Math.max(0, Math.min(design.getHeight() - 1, dy));
                int argb = sample(design, dx, dy);
                int a = (int) Math.round((argb >>> 24) * cov);
                if (a != 0) layer.setRGB(px, py, (a << 24) | (argb & 0xffffff));
            }
        }
        return layer;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Bilinear sample with premultiplied alpha; outside the image is transparent. */
    static int sample(BufferedImage img, double x, double y) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        double fx = x - ix, fy = y - iy;
        double a = 0, rr = 0, gg = 0, bb = 0;
        for (int j = 0; j < 2; j++) {
            for (int i = 0; i < 2; i++) {
                int sx = ix + i, sy = iy + j;
                double w = (i == 0 ? 1 - fx : fx) * (j == 0 ? 1 - fy : fy);
                if (w == 0 || sx < 0 || sy < 0 || sx >= img.getWidth() || sy >= img.getHeight()) continue;
                int p = img.getRGB(sx, sy);
                double pa = ((p >>> 24) / 255.0) * w;
                a += pa;
                rr += ((p >> 16) & 0xff) * pa;
                gg += ((p >> 8) & 0xff) * pa;
                bb += (p & 0xff) * pa;
            }
        }
        if (a <= 0.001) return 0;
        int A = (int) Math.round(Math.min(1, a) * 255);
        return (A << 24) | ((int) Math.round(rr / a) << 16) | ((int) Math.round(gg / a) << 8) | (int) Math.round(bb / a);
    }

    /** The 3×3 homography (row-major) taking the unit square's corners to the quad's (Heckbert). */
    static double[] squareToQuad(double[] q) {
        double x0 = q[0], y0 = q[1], x1 = q[2], y1 = q[3], x2 = q[4], y2 = q[5], x3 = q[6], y3 = q[7];
        double dx3 = x0 - x1 + x2 - x3, dy3 = y0 - y1 + y2 - y3;
        if (Math.abs(dx3) < 1e-9 && Math.abs(dy3) < 1e-9) {
            return new double[]{x1 - x0, x3 - x0, x0, y1 - y0, y3 - y0, y0, 0, 0, 1};
        }
        double dx1 = x1 - x2, dx2 = x3 - x2, dy1 = y1 - y2, dy2 = y3 - y2;
        double den = dx1 * dy2 - dx2 * dy1;
        double g = (dx3 * dy2 - dx2 * dy3) / den;
        double h = (dx1 * dy3 - dx3 * dy1) / den;
        return new double[]{x1 - x0 + g * x1, x3 - x0 + h * x3, x0, y1 - y0 + g * y1, y3 - y0 + h * y3, y0, g, h, 1};
    }

    static double[] invert(double[] m) {
        double a = m[0], b = m[1], c = m[2], d = m[3], e = m[4], f = m[5], g = m[6], h = m[7], i = m[8];
        double A = e * i - f * h, B = -(d * i - f * g), C = d * h - e * g;
        double det = a * A + b * B + c * C;
        if (Math.abs(det) < 1e-12) throw new IllegalArgumentException("The print area's corners do not form a surface");
        return new double[]{
            A / det, -(b * i - c * h) / det, (b * f - c * e) / det,
            B / det, (a * i - c * g) / det, -(a * f - c * d) / det,
            C / det, -(a * h - b * g) / det, (a * e - b * d) / det};
    }

    private static void multiply(BufferedImage base, BufferedImage layer, float alpha) {
        for (int y = 0; y < base.getHeight(); y++) {
            for (int x = 0; x < base.getWidth(); x++) {
                int l = layer.getRGB(x, y);
                double a = ((l >>> 24) / 255.0) * alpha;
                if (a <= 0) continue;
                int b = base.getRGB(x, y);
                int rr = mix((b >> 16) & 0xff, (l >> 16) & 0xff, a);
                int gg = mix((b >> 8) & 0xff, (l >> 8) & 0xff, a);
                int bb = mix(b & 0xff, l & 0xff, a);
                base.setRGB(x, y, (b & 0xff000000) | (rr << 16) | (gg << 8) | bb);
            }
        }
    }

    /** The blend that lights a print with the photo's own light; see {@link Transform}. */
    public static final String LIGHT = "light";

    /**
     * Lights the layer with the base photo's shading: each pixel of the print is darkened by how much
     * darker the photo is there than its evenly lit surface (the bright level under the print, its
     * 90th percentile of brightness). Unlike multiply, a white-ish blank does not dull the print.
     */
    static void light(BufferedImage base, BufferedImage layer, float alpha, Light light) {
        int w = base.getWidth(), h = base.getHeight();
        BufferedImage shade = light != null && light.photo() != null
            && light.photo().getWidth() == w && light.photo().getHeight() == h ? light.photo() : base;
        int ref = light != null && light.level() > 0 ? Math.min(light.level(), 255) : brightLevel(shade, layer);
        if (ref <= 0) return;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int l = layer.getRGB(x, y);
                double a = ((l >>> 24) / 255.0) * alpha;
                if (a <= 0) continue;
                int b = base.getRGB(x, y);
                double s = Math.min(1.0, luma(shade.getRGB(x, y)) / (double) ref);
                int rr = lerp((b >> 16) & 0xff, ((l >> 16) & 0xff) * s, a);
                int gg = lerp((b >> 8) & 0xff, ((l >> 8) & 0xff) * s, a);
                int bb = lerp(b & 0xff, (l & 0xff) * s, a);
                base.setRGB(x, y, (b & 0xff000000) | (rr << 16) | (gg << 8) | bb);
            }
        }
    }

    /**
     * The evenly lit brightness of a photo's surface inside an area: the 90th percentile of the
     * brightness of its pixels, so highlights and shadows do not move it. 0 for an empty area.
     */
    public static int lightLevel(BufferedImage photo, Area area) {
        BufferedImage layer = new BufferedImage(photo.getWidth(), photo.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = layer.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        if (area.quad()) {
            double[] c = area.corners();
            java.awt.geom.Path2D.Double p = new java.awt.geom.Path2D.Double();
            p.moveTo(c[0], c[1]);
            p.lineTo(c[2], c[3]);
            p.lineTo(c[4], c[5]);
            p.lineTo(c[6], c[7]);
            p.closePath();
            g.fill(p);
        } else {
            g.fill(new java.awt.geom.Rectangle2D.Double(area.x(), area.y(), area.w(), area.h()));
        }
        g.dispose();
        return brightLevel(photo, layer);
    }

    private static int brightLevel(BufferedImage base, BufferedImage layer) {
        int[] hist = new int[256];
        int covered = 0;
        for (int y = 0; y < base.getHeight(); y++) {
            for (int x = 0; x < base.getWidth(); x++) {
                if ((layer.getRGB(x, y) >>> 24) < 128) continue;
                hist[luma(base.getRGB(x, y))]++;
                covered++;
            }
        }
        if (covered == 0) return 0;
        int seen = 0;
        for (int v = 0; v < 256; v++) {
            seen += hist[v];
            if (seen >= covered * 0.9) return Math.max(v, 1);
        }
        return 255;
    }

    private static int luma(int rgb) {
        return (int) Math.round(0.299 * ((rgb >> 16) & 0xff) + 0.587 * ((rgb >> 8) & 0xff) + 0.114 * (rgb & 0xff));
    }

    private static int lerp(int base, double top, double a) {
        return (int) Math.max(0, Math.min(255, Math.round(base + (top - base) * a)));
    }

    private static int mix(int base, int top, double a) {
        double m = base * top / 255.0;
        return (int) Math.round(base + (m - base) * a);
    }

    /** PNG, or JPEG at high quality (an opaque copy; photos are opaque anyway and a fifth the size). */
    public static byte[] encode(BufferedImage img, String format) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!"jpg".equalsIgnoreCase(format) && !"jpeg".equalsIgnoreCase(format)) {
                ImageIO.write(img, "png", bytes);
                return bytes.toByteArray();
            }
            BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, img.getWidth(), img.getHeight());
            g.drawImage(img, 0, 0, null);
            g.dispose();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam p = writer.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(0.9f);
            try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
                writer.setOutput(out);
                writer.write(null, new IIOImage(rgb, null, null), p);
            } finally {
                writer.dispose();
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Mockup failed: " + e.getMessage(), e);
        }
    }

    /** Parses a transform map; missing fields take defaults. */
    public static Transform transform(Map<String, Object> m) {
        if (m == null) return Transform.DEFAULT;
        Object fit = m.get("fit");
        Object blend = m.get("blend");
        return new Transform(fit == null ? "contain" : fit.toString().toLowerCase(Locale.ROOT),
            m.get("rotate") instanceof Number n ? n.doubleValue() : 0,
            m.get("opacity") instanceof Number o ? o.doubleValue() : 1,
            blend == null ? "normal" : blend.toString().toLowerCase(Locale.ROOT),
            m.get("mode") == null ? Transform.PLACE : m.get("mode").toString());
    }
}
