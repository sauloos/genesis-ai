package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.platform.print.CoverDimensions;

import java.awt.image.BufferedImage;
import java.awt.image.Raster;

/**
 * A photo of a closed book made from three plates rendered once, offline, from a 3D scene of a
 * blank book, so any client's cover file can be laid on it with the scene's own light, shade and
 * gloss.
 * <ul>
 *   <li>{@code white}: the scene with the cover printed plain white;</li>
 *   <li>{@code dark}: the same with the cover printed black (what is left is the gloss, and the
 *       light the room adds);</li>
 *   <li>{@code uv}: for each pixel, where on the cover file it sees, written as (u, v, coverage):
 *       red is u times coverage, green is v times coverage and blue is coverage, with v counted
 *       from the bottom of the file, as the 3D tool counts it.</li>
 * </ul>
 * In linear light a cover of colour {@code c} gives {@code c * (white - dark) + dark}, which also
 * holds at the book's anti-aliased edges, where the cover covers part of the pixel. The plates
 * are 8 or 16 bits per channel; white and dark are sRGB, uv is linear.
 *
 * @param white  the scene with a white cover
 * @param dark   the scene with a black cover
 * @param uv     where each pixel sees the cover
 * @param dims   the cover file the scene was modelled with; a client's cover of another size (a
 *               thicker spine, a slightly different board) is mapped onto it piece by piece: the
 *               back panel, the spine and the front panel each keep to their own part
 * @param gain   how much brighter the photo is made than the plates (the plates are rendered dim
 *               so a white cover never clips); 1 leaves it as rendered
 */
public record BookScene(BufferedImage white, BufferedImage dark, BufferedImage uv, CoverDimensions dims, double gain) {

    public BookScene {
        if (white == null || dark == null || uv == null || dims == null) {
            throw new IllegalArgumentException("A book scene needs its white, dark and uv plates and its cover sizes");
        }
        if (white.getWidth() != dark.getWidth() || white.getWidth() != uv.getWidth()
            || white.getHeight() != dark.getHeight() || white.getHeight() != uv.getHeight()) {
            throw new IllegalArgumentException("A book scene's plates must be the same size");
        }
        if (!(gain > 0)) gain = 1;
    }

    /** Below this coverage a pixel shows no cover, only the light the cover throws on the room. */
    static final double SEEN = 0.02;

    private static final float[] SRGB8 = new float[256];
    private static final float[] SRGB16 = new float[65536];

    static {
        for (int i = 0; i < SRGB8.length; i++) SRGB8[i] = (float) toLinear(i / 255.0);
        for (int i = 0; i < SRGB16.length; i++) SRGB16[i] = (float) toLinear(i / 65535.0);
    }

    /** The photo of the book with {@code sheet} as its cover. */
    public BufferedImage composite(CoverSheet sheet) {
        int w = white.getWidth(), h = white.getHeight();
        Raster wr = white.getRaster(), dr = dark.getRaster(), ur = uv.getRaster();
        boolean w16 = wide(wr), d16 = wide(dr), u16 = wide(ur);
        double uvMax = u16 ? 65535.0 : 255.0;
        Cover cover = new Cover(sheet);
        float[] mean = cover.mean();
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        float[] art = new float[3];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double cov = ur.getSample(x, y, 2) / uvMax;
                if (cov >= SEEN) {
                    double u = ur.getSample(x, y, 0) / uvMax / cov;
                    double v = ur.getSample(x, y, 1) / uvMax / cov;
                    double xMm = mapX(u * dims.widthMm(), dims, sheet.dims());
                    double yMm = (1 - v) * dims.heightMm() * sheet.dims().heightMm() / dims.heightMm();
                    cover.sample(xMm, yMm, art);
                    if (cov < 1) { // an edge pixel: the part of it that is not cover takes the cover's mean
                        for (int c = 0; c < 3; c++) art[c] = (float) (art[c] * cov + mean[c] * (1 - cov));
                    }
                } else {
                    System.arraycopy(mean, 0, art, 0, 3);
                }
                int rgb = 0;
                for (int c = 0; c < 3; c++) {
                    double wl = lin(wr.getSample(x, y, c), w16);
                    double dl = lin(dr.getSample(x, y, c), d16);
                    double o = (art[c] * Math.max(0, wl - dl) + dl) * gain;
                    rgb = (rgb << 8) | encode(o);
                }
                out.setRGB(x, y, rgb);
            }
        }
        return out;
    }

    /**
     * Where a point {@code u} mm across the scene's cover falls on a cover of other sizes: the back
     * panel, the spine and the front panel are each stretched onto their own part.
     */
    static double mapX(double u, CoverDimensions scene, CoverDimensions client) {
        double ss = scene.spineXMm(), se = ss + scene.spineMm();
        double cs = client.spineXMm(), ce = cs + client.spineMm();
        if (u < ss) return u * cs / ss;
        if (u < se) return cs + (u - ss) * client.spineMm() / Math.max(1e-6, scene.spineMm());
        return ce + (u - se) * (client.widthMm() - ce) / Math.max(1e-6, scene.widthMm() - se);
    }

    /**
     * The box around everything the uv plate sees of the cover, {@code {x, y, w, h}} in pixels;
     * null when it sees none (not a uv plate).
     */
    public static int[] coverBounds(BufferedImage uv) {
        Raster r = uv.getRaster();
        if (r.getNumBands() < 3) return null;
        double max = wide(r) ? 65535.0 : 255.0;
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = -1, y1 = -1;
        for (int y = 0; y < uv.getHeight(); y++) {
            for (int x = 0; x < uv.getWidth(); x++) {
                if (r.getSample(x, y, 2) / max < SEEN) continue;
                x0 = Math.min(x0, x);
                y0 = Math.min(y0, y);
                x1 = Math.max(x1, x);
                y1 = Math.max(y1, y);
            }
        }
        return x1 < 0 ? null : new int[]{x0, y0, x1 - x0 + 1, y1 - y0 + 1};
    }

    private static boolean wide(Raster r) {
        return r.getSampleModel().getSampleSize(0) > 8;
    }

    private static double lin(int sample, boolean wide) {
        return wide ? SRGB16[sample & 0xffff] : SRGB8[sample & 0xff];
    }

    static double toLinear(double s) {
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    static int encode(double lin) {
        double l = Math.max(0, Math.min(1, lin));
        double s = l <= 0.0031308 ? l * 12.92 : 1.055 * Math.pow(l, 1 / 2.4) - 0.055;
        return (int) Math.round(s * 255);
    }

    /** The cover file in linear light, sampled bilinearly by millimetre. */
    private static final class Cover {
        private final int w, h;
        private final float[] px;
        private final double perMm;

        Cover(CoverSheet sheet) {
            BufferedImage img = sheet.image();
            w = img.getWidth();
            h = img.getHeight();
            perMm = sheet.pxPerMm();
            int[] rgb = img.getRGB(0, 0, w, h, null, 0, w);
            px = new float[w * h * 3];
            for (int i = 0; i < rgb.length; i++) {
                px[i * 3] = SRGB8[(rgb[i] >> 16) & 0xff];
                px[i * 3 + 1] = SRGB8[(rgb[i] >> 8) & 0xff];
                px[i * 3 + 2] = SRGB8[rgb[i] & 0xff];
            }
        }

        float[] mean() {
            double[] s = new double[3];
            for (int i = 0; i < px.length; i++) s[i % 3] += px[i];
            int n = Math.max(1, w * h);
            return new float[]{(float) (s[0] / n), (float) (s[1] / n), (float) (s[2] / n)};
        }

        void sample(double xMm, double yMm, float[] out) {
            double fx = Math.max(0, Math.min(w - 1, xMm * perMm - 0.5));
            double fy = Math.max(0, Math.min(h - 1, yMm * perMm - 0.5));
            int x0 = (int) fx, y0 = (int) fy;
            int x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
            double ax = fx - x0, ay = fy - y0;
            for (int c = 0; c < 3; c++) {
                double top = px[(y0 * w + x0) * 3 + c] * (1 - ax) + px[(y0 * w + x1) * 3 + c] * ax;
                double bot = px[(y1 * w + x0) * 3 + c] * (1 - ax) + px[(y1 * w + x1) * 3 + c] * ax;
                out[c] = (float) (top * (1 - ay) + bot * ay);
            }
        }
    }
}
