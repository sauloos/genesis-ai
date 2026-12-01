package ai.genesisbrands.fulfilment.render;

import java.awt.image.BufferedImage;

/**
 * A design printed as a wrap round a mug or bottle, seen from one side. A camera sees a little under
 * half the circumference: the middle of that arc square on, its edges squeezed as the surface turns
 * away. {@link #face} cuts that arc out of the flat wrap and squeezes it the same way, so a photo's
 * print area (the visible face, edge to edge) shows what the partner's wrap really looks like from
 * there. The rest of the wrap shows by turning the product ({@code turn}).
 * <p>
 * Comes from a print area with a {@code circumference}: the wrap is the area's width, centred on
 * the side facing the camera at turn 0 (the print partners centre a wrap opposite the handle).
 * Where the wrap does not reach (the gap at a handle) the face is transparent.
 *
 * @param wrapWidth     the wrap's printed width, in spec units
 * @param circumference the product's circumference, in the same units
 */
public record Cylinder(double wrapWidth, double circumference) {

    /** How far round the camera sees on each side of the middle, in degrees. */
    public static final double SEEN = 80;

    /** The views a client can turn a wrapped product to. */
    public static final int[] TURNS = {-90, 0, 90};

    /** The wrap a spec prints, or null when nothing on it wraps. */
    public static Cylinder of(PrintSpec spec) {
        if (spec == null) return null;
        for (PrintSpec.PrintArea a : spec.printAreas()) {
            if (a.circumference() > 0 && a.w() > 0) return new Cylinder(a.w(), a.circumference());
        }
        return null;
    }

    /** Turns to the nearest view in {@link #TURNS}; anything unreadable is the front. */
    public static int view(Integer turn) {
        if (turn == null) return 0;
        int best = 0;
        for (int t : TURNS) if (Math.abs(t - turn) < Math.abs(best - turn)) best = t;
        return best;
    }

    /**
     * The visible face of {@code wrap} (the flat print file, as wide as {@link #wrapWidth}), turned
     * {@code turnDegrees} (positive shows more of the wrap's right-hand end).
     */
    public BufferedImage face(BufferedImage wrap, double turnDegrees) {
        int dw = wrap.getWidth(), h = wrap.getHeight();
        double pxPerUnit = dw / wrapWidth;
        double r = circumference / (2 * Math.PI);
        double seen = Math.toRadians(SEEN);
        int w = Math.max(1, (int) Math.round(2 * r * Math.sin(seen) * pxPerUnit));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        double middle = wrapWidth / 2 + Math.toRadians(turnDegrees) * r;
        for (int x = 0; x < w; x++) {
            double s = ((x + 0.5) / w) * 2 - 1;
            double theta = Math.asin(Math.max(-1, Math.min(1, s * Math.sin(seen))));
            double along = middle + theta * r;
            // Round the back, the wrap starts again from the other end (when it goes all the way round).
            along = ((along % circumference) + circumference) % circumference;
            double dx = along * pxPerUnit - 0.5;
            if (dx < -0.5 || dx > dw - 0.5) continue;
            int sx = (int) Math.max(0, Math.min(dw - 1, Math.round(dx)));
            for (int y = 0; y < h; y++) out.setRGB(x, y, toArgb(wrap.getRGB(sx, y), wrap.getColorModel().hasAlpha()));
        }
        return out;
    }

    private static int toArgb(int rgb, boolean alpha) {
        return alpha ? rgb : 0xff000000 | rgb;
    }
}
