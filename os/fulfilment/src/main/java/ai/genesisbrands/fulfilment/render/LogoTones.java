package ai.genesisbrands.fulfilment.render;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a logo has both dark and light shapes, such as a letter knocked out of a disc. A
 * one-tone method (engraving) can keep such a logo only by leaving the light shapes uncut; a logo
 * that is all light, or all dark, is left as it is.
 * <p>
 * The cut is at the luminance the engraving knockout filter in {@link LayoutComposer} uses.
 */
final class LogoTones {

    /** Lighter than this is left uncut. Matches the filter: alpha' = 2·alpha − 2.4·luminance, cut at 0.5. */
    static final double LIGHT = 0.625;
    /** Darker than this is a shape the laser cuts. */
    static final double DARK = 0.45;

    private static final Pattern HEX = Pattern.compile("#([0-9a-fA-F]{6}|[0-9a-fA-F]{3})(?![0-9a-fA-F])");
    private static final Pattern RGB = Pattern.compile("rgba?\\(\\s*(\\d{1,3})[\\s,]+(\\d{1,3})[\\s,]+(\\d{1,3})");

    private LogoTones() {}

    static boolean mixed(BrandTokens t) {
        try {
            if (t.logoSvg() != null) return mixedSvg(t.logoSvg());
            if (t.logoDataUri() != null) return mixedRaster(t.logoDataUri());
        } catch (Exception e) {
            return false;
        }
        return false;
    }

    /** The colours an SVG names. A shape with no fill is black, which only matters with a light one. */
    static boolean mixedSvg(String svg) {
        boolean dark = false, light = false;
        Matcher m = HEX.matcher(svg);
        while (m.find()) {
            double l = luminance(hex(m.group(1)));
            dark |= l < DARK;
            light |= l > LIGHT;
        }
        Matcher r = RGB.matcher(svg);
        while (r.find()) {
            int c = Integer.parseInt(r.group(1)) << 16 | Integer.parseInt(r.group(2)) << 8 | Integer.parseInt(r.group(3));
            double l = luminance(c & 0xffffff);
            dark |= l < DARK;
            light |= l > LIGHT;
        }
        String lower = svg.toLowerCase(Locale.ROOT);
        light |= lower.contains("\"white\"") || lower.contains(":white");
        dark |= lower.contains("\"black\"") || lower.contains(":black");
        return dark && light;
    }

    /** A raster logo with at least 2% of its opaque pixels on each side of the cut. */
    static boolean mixedRaster(String dataUri) throws Exception {
        int comma = dataUri.indexOf(',');
        if (comma < 0 || dataUri.startsWith("data:image/svg")) {
            return comma >= 0 && mixedSvg(new String(Base64.getDecoder().decode(dataUri.substring(comma + 1)), java.nio.charset.StandardCharsets.UTF_8));
        }
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(dataUri.substring(comma + 1))));
        if (img == null) return false;
        int w = img.getWidth(), h = img.getHeight();
        int step = Math.max(1, (int) Math.sqrt((double) w * h / 20_000));
        int opaque = 0, dark = 0, light = 0;
        for (int y = 0; y < h; y += step) {
            for (int x = 0; x < w; x += step) {
                int p = img.getRGB(x, y);
                if ((p >>> 24) < 128) continue;
                opaque++;
                double l = luminance(p & 0xffffff);
                if (l < DARK) dark++;
                else if (l > LIGHT) light++;
            }
        }
        // A logo on an opaque white square is light-and-dark too; a knockout makes the square see-through, which is right.
        return opaque > 0 && dark > opaque * 0.02 && light > opaque * 0.02;
    }

    private static int hex(String h) {
        if (h.length() == 3) h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
        return Integer.parseInt(h, 16);
    }

    /** Luminance from gamma-encoded sRGB, as the filter computes it. */
    static double luminance(int rgb) {
        return (0.2126 * ((rgb >> 16) & 255) + 0.7152 * ((rgb >> 8) & 255) + 0.0722 * (rgb & 255)) / 255.0;
    }
}
