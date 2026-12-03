package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.ClientAssetStore;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Both sides of a flat two-sided product (a business card, a postcard) laid on a desk: the back
 * behind and turned one way, the front on top and turned the other, overlapping a little, each
 * with a soft shadow. Drawn from the design's own side images, so it needs no product photo.
 */
public final class TwoUpScene {

    static final int W = 1600;
    static final int H = 1200;

    private TwoUpScene() {}

    /** The scene as a JPEG. */
    public static byte[] jpg(BufferedImage front, BufferedImage back) {
        return MockupCompositor.encode(render(front, back), "jpg");
    }

    static BufferedImage render(BufferedImage front, BufferedImage back) {
        BufferedImage out = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        // A soft studio surface, lighter at the top.
        g.setPaint(new GradientPaint(0, 0, new Color(0xEEEDEA), 0, H, new Color(0xD9D7D2)));
        g.fillRect(0, 0, W, H);

        double ratio = (double) front.getWidth() / Math.max(1, front.getHeight());
        boolean landscape = ratio >= 1;
        // Each card takes a little over half the width (landscape) or ~38% (portrait), overlapping.
        double cw = landscape ? W * 0.52 : W * 0.34;
        double ch = cw / ratio;
        if (ch > H * 0.62) {
            ch = H * 0.62;
            cw = ch * ratio;
        }
        double[] backAt = landscape ? new double[] {W * 0.36, H * 0.40} : new double[] {W * 0.39, H * 0.48};
        double[] frontAt = landscape ? new double[] {W * 0.62, H * 0.60} : new double[] {W * 0.61, H * 0.52};
        card(g, back, backAt[0], backAt[1], cw, ch, Math.toRadians(-7));
        card(g, front, frontAt[0], frontAt[1], cw, ch, Math.toRadians(4));
        g.dispose();
        return out;
    }

    /** One card centred at (cx, cy), turned by {@code angle}, with a layered soft shadow. */
    private static void card(Graphics2D g, BufferedImage img, double cx, double cy, double w, double h, double angle) {
        AffineTransform saved = g.getTransform();
        g.translate(cx, cy);
        g.rotate(angle);
        double r = Math.min(w, h) * 0.025;
        // A cheap blur: widening rectangles at falling opacity, offset down and right.
        for (int i = 12; i >= 1; i--) {
            float a = 0.018f;
            g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, a));
            g.setColor(Color.BLACK);
            double s = i * 2.2;
            g.fill(new RoundRectangle2D.Double(-w / 2 - s + 10, -h / 2 - s + 16, w + 2 * s, h + 2 * s, r + s, r + s));
        }
        g.setComposite(AlphaComposite.SrcOver);
        RoundRectangle2D face = new RoundRectangle2D.Double(-w / 2, -h / 2, w, h, r, r);
        g.setColor(Color.WHITE);
        g.fill(face);
        g.setClip(face);
        g.drawImage(img, (int) Math.round(-w / 2), (int) Math.round(-h / 2), (int) Math.round(w), (int) Math.round(h), null);
        g.setClip(null);
        // A hairline edge so a white card still reads against the surface.
        g.setColor(new Color(0, 0, 0, 28));
        g.draw(face);
        g.setTransform(saved);
    }

    /**
     * The storage keys of a design's first two side images ({@code face-*} formats, in the order
     * they were saved), or an empty list when it has fewer than two sides.
     */
    public static List<String> sideKeys(List<ClientAssetStore.StoredFormat> formats) {
        List<String> keys = new ArrayList<>();
        if (formats == null) return keys;
        for (ClientAssetStore.StoredFormat f : formats) {
            if (f.key() != null && f.key().startsWith("face-") && keys.size() < 2) keys.add(f.storageKey());
        }
        return keys.size() == 2 ? keys : List.of();
    }

    /** True when a design has two side images and its product is flat and two-sided. */
    public static boolean fits(PrintSpec spec, List<ClientAssetStore.StoredFormat> formats) {
        if (spec == null) return false;
        List<PrintSpec.Face> faces = spec.faces();
        if (faces.size() != 2 || faces.stream().anyMatch(PrintSpec.Face::folded)) return false;
        return sideKeys(formats).size() == 2;
    }
}
