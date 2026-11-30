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
     * x,y of the top-left, top-right, bottom-right and bottom-left corners.
     */
    public record Area(double x, double y, double w, double h, double[] corners) {
        public Area(double x, double y, double w, double h) {
            this(x, y, w, h, null);
        }

        public boolean quad() {
            return corners != null && corners.length == 8;
        }

        /** Reads {@code {x, y, w, h, corners?: [[x,y] ×4]}}; a quad's bounding box fills x/y/w/h when they are missing. */
        public static Area from(Map<?, ?> m) {
            double[] c = null;
            if (m.get("corners") instanceof List<?> pts && pts.size() == 4) {
                c = new double[8];
                for (int i = 0; i < 4; i++) {
                    if (!(pts.get(i) instanceof List<?> p) || p.size() != 2
                        || !(p.get(0) instanceof Number px) || !(p.get(1) instanceof Number py)) {
                        c = null;
                        break;
                    }
                    c[i * 2] = px.doubleValue();
                    c[i * 2 + 1] = py.doubleValue();
                }
            }
            double x = num(m, "x"), y = num(m, "y"), w = num(m, "w"), h = num(m, "h");
            if (c != null && (w <= 0 || h <= 0)) {
                double minX = Math.min(Math.min(c[0], c[2]), Math.min(c[4], c[6]));
                double maxX = Math.max(Math.max(c[0], c[2]), Math.max(c[4], c[6]));
                double minY = Math.min(Math.min(c[1], c[3]), Math.min(c[5], c[7]));
                double maxY = Math.max(Math.max(c[1], c[3]), Math.max(c[5], c[7]));
                x = minX; y = minY; w = maxX - minX; h = maxY - minY;
            }
            return new Area(x, y, w, h, c);
        }

        private static double num(Map<?, ?> m, String k) {
            return m.get(k) instanceof Number n ? n.doubleValue() : 0;
        }
    }

    /**
     * How the design sits in the area.
     *
     * @param fit     {@code contain} or {@code cover}
     * @param rotate  degrees clockwise
     * @param opacity 0 to 1
     * @param blend   {@code normal} or {@code multiply}
     */
    public record Transform(String fit, double rotate, double opacity, String blend) {
        public static final Transform DEFAULT = new Transform("contain", 0, 1, "normal");
    }

    /** The placed rectangle for a design of {@code dw × dh} in an area (before rotation). */
    static double[] place(double dw, double dh, Area a, String fit) {
        return place(dw, dh, a.x(), a.y(), a.w(), a.h(), fit);
    }

    private static double[] place(double dw, double dh, double ax, double ay, double aw, double ah, String fit) {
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
        Transform tr = t == null ? Transform.DEFAULT : t;
        BufferedImage out = new BufferedImage(base.getWidth(), base.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(base, 0, 0, null);

        // Draw the design onto its own layer, then blend that layer into the base.
        BufferedImage layer = area.quad() ? warp(design, area, tr.fit(), base.getWidth(), base.getHeight())
            : flat(design, area, tr, base.getWidth(), base.getHeight());

        float alpha = (float) Math.max(0, Math.min(1, tr.opacity()));
        if ("multiply".equalsIgnoreCase(tr.blend())) {
            multiply(out, layer, alpha);
        } else {
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
            g.drawImage(layer, 0, 0, null);
        }
        g.dispose();
        return out;
    }

    private static BufferedImage flat(BufferedImage design, Area area, Transform tr, int bw, int bh) {
        BufferedImage layer = new BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D lg = layer.createGraphics();
        lg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        lg.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        lg.clip(new java.awt.geom.Rectangle2D.Double(area.x(), area.y(), area.w(), area.h()));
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
     * Warps the design onto the area's quad. The design is first fitted into a flat rectangle
     * the quad's average width and height (so it keeps its proportions), then each pixel of the
     * quad's bounding box is mapped back through the inverse homography and sampled bilinearly;
     * points outside the design are transparent, which also softens its edges.
     */
    private static BufferedImage warp(BufferedImage design, Area area, String fit, int bw, int bh) {
        double[] c = area.corners();
        double vw = (dist(c, 0, 1) + dist(c, 3, 2)) / 2;
        double vh = (dist(c, 0, 3) + dist(c, 1, 2)) / 2;
        BufferedImage layer = new BufferedImage(bw, bh, BufferedImage.TYPE_INT_ARGB);
        if (vw < 1 || vh < 1) return layer;
        double[] r = place(design.getWidth(), design.getHeight(), 0, 0, vw, vh, fit);
        double[] inv = invert(squareToQuad(c));
        int x0 = clamp((int) Math.floor(area.x()), 0, bw - 1), x1 = clamp((int) Math.ceil(area.x() + area.w()), 0, bw - 1);
        int y0 = clamp((int) Math.floor(area.y()), 0, bh - 1), y1 = clamp((int) Math.ceil(area.y() + area.h()), 0, bh - 1);
        double sx = design.getWidth() / r[2], sy = design.getHeight() / r[3];
        for (int py = y0; py <= y1; py++) {
            for (int px = x0; px <= x1; px++) {
                double X = px + 0.5, Y = py + 0.5;
                double den = inv[6] * X + inv[7] * Y + inv[8];
                if (den == 0) continue;
                double u = (inv[0] * X + inv[1] * Y + inv[2]) / den;
                double v = (inv[3] * X + inv[4] * Y + inv[5]) / den;
                if (u < 0 || u > 1 || v < 0 || v > 1) continue;
                double dx = (u * vw - r[0]) * sx - 0.5;
                double dy = (v * vh - r[1]) * sy - 0.5;
                int argb = sample(design, dx, dy);
                if ((argb >>> 24) != 0) layer.setRGB(px, py, argb);
            }
        }
        return layer;
    }

    private static double dist(double[] c, int a, int b) {
        return Math.hypot(c[a * 2] - c[b * 2], c[a * 2 + 1] - c[b * 2 + 1]);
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
            blend == null ? "normal" : blend.toString().toLowerCase(Locale.ROOT));
    }
}
