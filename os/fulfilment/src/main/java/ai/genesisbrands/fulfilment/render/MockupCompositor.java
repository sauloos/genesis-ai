package ai.genesisbrands.fulfilment.render;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * Composites a rendered design onto a product photo's print area (Java2D, no browser).
 * <p>
 * The print area is in base-image pixels. The transform fits the design into it ({@code contain},
 * the default, or {@code cover}, clipped to the area), rotates it about the area's centre, and
 * applies an opacity; {@code multiply} blending lets fabric folds and shading show through.
 */
public final class MockupCompositor {

    private MockupCompositor() {}

    /** A print area on the base image, in its pixels. */
    public record Area(double x, double y, double w, double h) {}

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
        double sx = a.w() / dw;
        double sy = a.h() / dh;
        double s = "cover".equalsIgnoreCase(fit) ? Math.max(sx, sy) : Math.min(sx, sy);
        double w = dw * s;
        double h = dh * s;
        return new double[]{a.x() + (a.w() - w) / 2, a.y() + (a.h() - h) / 2, w, h};
    }

    public static byte[] composite(byte[] basePng, byte[] designPng, Area area, Transform t) {
        try {
            BufferedImage base = ImageIO.read(new ByteArrayInputStream(basePng));
            BufferedImage design = ImageIO.read(new ByteArrayInputStream(designPng));
            if (base == null || design == null) throw new IllegalArgumentException("Mockup images could not be decoded");
            Transform tr = t == null ? Transform.DEFAULT : t;
            BufferedImage out = new BufferedImage(base.getWidth(), base.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            g.drawImage(base, 0, 0, null);

            // Draw the design onto its own layer, then blend that layer into the base.
            BufferedImage layer = new BufferedImage(base.getWidth(), base.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D lg = layer.createGraphics();
            lg.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            lg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            lg.clip(new java.awt.geom.Rectangle2D.Double(area.x(), area.y(), area.w(), area.h()));
            double[] r = place(design.getWidth(), design.getHeight(), area, tr.fit());
            AffineTransform at = new AffineTransform();
            at.rotate(Math.toRadians(tr.rotate()), area.x() + area.w() / 2, area.y() + area.h() / 2);
            at.translate(r[0], r[1]);
            at.scale(r[2] / design.getWidth(), r[3] / design.getHeight());
            lg.drawImage(design, at, null);
            lg.dispose();

            float alpha = (float) Math.max(0, Math.min(1, tr.opacity()));
            if ("multiply".equalsIgnoreCase(tr.blend())) {
                multiply(out, layer, alpha);
            } else {
                g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
                g.drawImage(layer, 0, 0, null);
            }
            g.dispose();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(out, "png", bytes);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Mockup failed: " + e.getMessage(), e);
        }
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

    /** Parses a transform map from {@code mockupsJson}; missing fields take defaults. */
    public static Transform transform(java.util.Map<String, Object> m) {
        if (m == null) return Transform.DEFAULT;
        Object fit = m.get("fit");
        Object blend = m.get("blend");
        return new Transform(fit == null ? "contain" : fit.toString().toLowerCase(Locale.ROOT),
            m.get("rotate") instanceof Number n ? n.doubleValue() : 0,
            m.get("opacity") instanceof Number o ? o.doubleValue() : 1,
            blend == null ? "normal" : blend.toString().toLowerCase(Locale.ROOT));
    }
}
