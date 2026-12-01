package ai.genesisbrands.fulfilment.render;

import java.awt.image.BufferedImage;

/**
 * Makes a design look engraved, for mockups of products a partner laser-engraves (a coated brass
 * pen, an engraved glass): the laser removes the coating or frosts the surface, so the mark is one
 * tone, whatever colours the design has.
 * <ol>
 *   <li>Coverage is all or nothing, as for embroidery: an opaque design loses its background.</li>
 *   <li>Detail finer than the laser holds (about 1/400 of the design's width) is dropped.</li>
 *   <li>Every covered pixel becomes {@code tone} (the exposed metal or frosted glass), with a fine
 *       horizontal grain and a slightly darker edge where the cut drops below the surface.</li>
 * </ol>
 * The result is composited with normal blending at full opacity.
 */
public final class EngravingLook {

    /** Brass under a lacquered pen, when a template does not name a tone. */
    public static final String DEFAULT_TONE = "#c8a253";

    private EngravingLook() {}

    public static BufferedImage apply(BufferedImage design, int toneRgb) {
        BufferedImage src = EmbroideryLook.shrink(EmbroideryLook.toArgb(design), EmbroideryLook.MAX_SIDE * 2);
        int w = src.getWidth(), h = src.getHeight();
        int[] px = src.getRGB(0, 0, w, h, null, 0, w);

        boolean[] on = EmbroideryLook.coverage(px, w, h);
        int r = Math.max(1, Math.round(Math.max(w, h) / 800f));
        on = EmbroideryLook.dilate(EmbroideryLook.erode(on, w, h, r), w, h, r);

        int[] out = new int[w * h];
        int edge = Math.max(1, Math.round(Math.max(w, h) / 600f));
        for (int y = 0; y < h; y++) {
            // A fine horizontal grain: the laser's passes.
            double grain = 0.94 + 0.06 * Math.sin(y * 1.7) * Math.sin(y * 0.31);
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (!on[i]) continue;
                boolean border = false;
                for (int d = 1; d <= edge && !border; d++) {
                    border = x - d < 0 || !on[i - d] || y - d < 0 || !on[i - d * w];
                }
                out[i] = 0xff000000 | shade(toneRgb, border ? grain * 0.78 : grain);
            }
        }
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, w, h, out, 0, w);
        return img;
    }

    /** {@code #rrggbb} as an RGB int, or the default brass tone. */
    public static int tone(String hex) {
        String h = hex == null ? "" : hex.trim().replace("#", "");
        if (h.matches("[0-9a-fA-F]{6}")) return Integer.parseInt(h, 16);
        return Integer.parseInt(DEFAULT_TONE.substring(1), 16);
    }

    private static int shade(int rgb, double f) {
        int r = (int) Math.min(255, ((rgb >> 16) & 0xff) * f);
        int g = (int) Math.min(255, ((rgb >> 8) & 0xff) * f);
        int b = (int) Math.min(255, (rgb & 0xff) * f);
        return (r << 16) | (g << 8) | b;
    }
}
