package ai.genesisbrands.fulfilment.render;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which tone a design's logo takes on each product colour: the brand's own colours, a dark
 * one-colour logo or a light (reversed) one. Auto picks whichever reads best on that colour; the
 * client can fix one tone for every colour and change single colours ({@link Setting}). A tone
 * below {@link #READABLE} against its colour is "hard to see". Only designs printed without a
 * background (merch on a garment) change tone; the tone renders swap the ink, never the layout.
 */
public final class LogoTone {

    public static final String AUTO = "auto";
    public static final String BRAND = "brand";
    public static final String DARK = "dark";
    public static final String LIGHT = "light";
    public static final String DARK_INK = "#141414";
    public static final String LIGHT_INK = "#ffffff";
    /** The usual contrast bar for large graphics. */
    public static final double READABLE = 3.0;
    /** The product option that holds the {@link Setting}. */
    public static final String OPTION = "logoTone";

    private static final int BUCKETS = 64;
    private static final List<String> TONES = List.of(BRAND, DARK, LIGHT);

    private LogoTone() {}

    public static boolean isTone(Object v) {
        return v instanceof String s && TONES.contains(s);
    }

    /** The client's choice: {@code all} (auto, brand, dark or light) and single-colour changes. */
    public record Setting(String all, Map<String, String> colours) {
        public static final Setting AUTO_ALL = new Setting(AUTO, Map.of());

        public Setting {
            all = all == null || !(AUTO.equals(all) || isTone(all)) ? AUTO : all;
            Map<String, String> c = new LinkedHashMap<>();
            if (colours != null) colours.forEach((k, v) -> { if (k != null && isTone(v)) c.put(k, v); });
            colours = Map.copyOf(c);
        }

        /** Reads the option value; anything unreadable is Auto with no changes. */
        public static Setting of(Object option) {
            if (!(option instanceof Map<?, ?> m)) return AUTO_ALL;
            Map<String, String> c = new LinkedHashMap<>();
            if (m.get("colours") instanceof Map<?, ?> cs) {
                cs.forEach((k, v) -> { if (k != null && v != null) c.put(String.valueOf(k), String.valueOf(v)); });
            }
            return new Setting(m.get("all") == null ? null : String.valueOf(m.get("all")), c);
        }

        public boolean isDefault() {
            return AUTO.equals(all) && colours.isEmpty();
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("all", all);
            m.put("colours", new LinkedHashMap<>(colours));
            return m;
        }
    }

    /**
     * What a design's own render looks like: its tone ({@code mainTone}), whether "brand colours"
     * is a choice of its own (a logo with colour, not just black or white) and how its opaque
     * pixels spread over luminance, to judge the brand colours against a product colour.
     */
    public record Ink(String mainTone, boolean brandOffered, double[] histogram) {
        public static final Ink UNKNOWN = new Ink(DARK, false, null);

        public List<String> choices() {
            return brandOffered ? List.of(BRAND, DARK, LIGHT) : List.of(DARK, LIGHT);
        }
    }

    /**
     * Measures a design's preview PNG. The colour way the art director placed decides when it is
     * one-colour or reversed; a full-colour design that is all black (or all white) counts as dark
     * (or light), so "brand colours" is only offered when the logo actually has colour.
     */
    public static Ink measure(byte[] png, String colourway) {
        BufferedImage img;
        try {
            img = png == null ? null : ImageIO.read(new ByteArrayInputStream(png));
        } catch (IOException | RuntimeException e) {
            img = null;
        }
        double[] hist = new double[BUCKETS];
        long opaque = 0;
        long neutral = 0;
        double lumSum = 0;
        if (img != null) {
            int w = img.getWidth();
            int h = img.getHeight();
            int step = Math.max(1, (int) Math.sqrt((double) w * h / 160_000.0));
            for (int y = 0; y < h; y += step) {
                for (int x = 0; x < w; x += step) {
                    int argb = img.getRGB(x, y);
                    if ((argb >>> 24) < 128) continue;
                    int r = (argb >> 16) & 0xff, g = (argb >> 8) & 0xff, b = argb & 0xff;
                    double lum = luminance(r, g, b);
                    int max = Math.max(r, Math.max(g, b));
                    int min = Math.min(r, Math.min(g, b));
                    if (max < 24 || (max - min) / (double) max < 0.15) neutral++;
                    hist[Math.min(BUCKETS - 1, (int) (lum * BUCKETS))]++;
                    lumSum += lum;
                    opaque++;
                }
            }
        }
        if (opaque > 0) for (int i = 0; i < BUCKETS; i++) hist[i] /= opaque;
        String cw = colourway == null ? "" : colourway.toLowerCase(Locale.ROOT);
        String main;
        if ("reversed".equals(cw)) main = LIGHT;
        else if ("one".equals(cw)) main = DARK;
        else if (opaque == 0) main = DARK;
        else if (neutral >= opaque * 0.9) main = lumSum / opaque < 0.5 ? DARK : LIGHT;
        else main = BRAND;
        return new Ink(main, BRAND.equals(main), opaque == 0 ? null : hist);
    }

    /** The contrast of a tone against a product colour; the brand's colours are judged at their weakest fifth. */
    public static double contrast(Ink ink, String tone, String hex) {
        if (hex == null) return 21;
        if (DARK.equals(tone)) return Colours.contrast(DARK_INK, hex);
        if (LIGHT.equals(tone)) return Colours.contrast(LIGHT_INK, hex);
        if (ink == null || ink.histogram() == null) return Colours.contrast(DARK_INK, hex);
        double g = Colours.luminance(hex);
        double[] ratios = new double[BUCKETS];
        Integer[] order = new Integer[BUCKETS];
        for (int i = 0; i < BUCKETS; i++) {
            double l = (i + 0.5) / BUCKETS;
            ratios[i] = (Math.max(l, g) + 0.05) / (Math.min(l, g) + 0.05);
            order[i] = i;
        }
        java.util.Arrays.sort(order, (a, b) -> Double.compare(ratios[a], ratios[b]));
        double seen = 0;
        for (int i : order) {
            seen += ink.histogram()[i];
            if (seen >= 0.2) return ratios[i];
        }
        return ratios[order[BUCKETS - 1]];
    }

    /** Auto: the brand's colours when they reach {@link #READABLE}, else the dark or light logo, whichever contrasts more. */
    public static String auto(Ink ink, String hex) {
        if (hex == null) return ink.mainTone();
        if (ink.brandOffered() && contrast(ink, BRAND, hex) >= READABLE) return BRAND;
        return Colours.contrast(DARK_INK, hex) >= Colours.contrast(LIGHT_INK, hex) ? DARK : LIGHT;
    }

    /** The tone for one product colour: its own change, else the all-colours choice, else Auto. */
    public static String resolve(Setting s, Ink ink, String colourKey, String hex) {
        Setting set = s == null ? Setting.AUTO_ALL : s;
        String own = colourKey == null ? null : set.colours().get(colourKey);
        if (offered(ink, own)) return own;
        if (offered(ink, set.all())) return set.all();
        return auto(ink, hex);
    }

    private static boolean offered(Ink ink, String tone) {
        return isTone(tone) && (!BRAND.equals(tone) || ink.brandOffered());
    }

    /** The ink of a one-colour tone. */
    public static String inkOf(String tone) {
        return LIGHT.equals(tone) ? LIGHT_INK : DARK_INK;
    }

    /** The colour way of a logo family file that already is this tone. */
    public static String colourwayOf(String tone) {
        return LIGHT.equals(tone) ? "reversed" : DARK.equals(tone) ? "one" : "full";
    }

    /**
     * The brand in one ink: every colour role takes the ink and the paper the opposite, so text
     * and marks read as one colour on the product (the layout itself is unchanged).
     */
    public static BrandTokens tokens(BrandTokens t, String tone) {
        String ink = inkOf(tone);
        String ground = LIGHT.equals(tone) ? DARK_INK : LIGHT_INK;
        return new BrandTokens(t.name(), t.tagline(), ink, ink, ink, ink, ground, t.headingFont(), t.bodyFont(),
            t.logoSvg(), t.logoDataUri(), t.logoUrl(), t.sample());
    }

    /** The content with every background on the paper, so no panel fills in the one ink. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> content(Map<String, Object> content) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (content == null) return out;
        content.forEach((k, v) -> {
            if ("background".equals(k)) out.put(k, "paper");
            else if (v instanceof Map<?, ?> m) out.put(k, content((Map<String, Object>) m));
            else if (v instanceof List<?> l) out.put(k, l.stream()
                .map(x -> x instanceof Map<?, ?> xm ? (Object) content((Map<String, Object>) xm) : x).toList());
            else out.put(k, v);
        });
        return out;
    }

    /**
     * A raster logo in one ink. Light pixels become see-through (a white box or a white knock-out
     * inside the mark shows the product through it), the rest take the ink: the same cut as the
     * engraving filter, alpha' = 2·alpha − 2.4·luminance.
     */
    public static byte[] recolourRaster(byte[] image, String ink) throws IOException {
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(image));
        if (src == null) throw new IOException("Unreadable logo image");
        int rgb = Integer.parseInt(ink.substring(1), 16);
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < src.getHeight(); y++) {
            for (int x = 0; x < src.getWidth(); x++) {
                int p = src.getRGB(x, y);
                double a = (p >>> 24) / 255.0;
                double lum = luminance((p >> 16) & 0xff, (p >> 8) & 0xff, p & 0xff);
                double a2 = Math.max(0, Math.min(1, 2 * a - 2.4 * lum));
                out.setRGB(x, y, ((int) Math.round(a2 * 255) << 24) | rgb);
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bytes);
        return bytes.toByteArray();
    }

    private static final Pattern SVG_COLOUR = Pattern.compile("(fill|stroke)\\s*([:=])\\s*([\"']?)(#[0-9a-fA-F]{3,6}|white|black)\\b");

    /** An SVG logo in one ink: light fills become see-through, the rest take the ink. */
    public static String recolourSvg(String svg, String ink) {
        Matcher m = SVG_COLOUR.matcher(svg);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String c = m.group(4).toLowerCase(Locale.ROOT);
            String hex = "white".equals(c) ? "#ffffff" : "black".equals(c) ? "#000000"
                : c.length() == 4 ? "#" + c.charAt(1) + c.charAt(1) + c.charAt(2) + c.charAt(2) + c.charAt(3) + c.charAt(3) : c;
            String to = hex.length() == 7 && Colours.luminance(hex) > 0.6 ? "none" : ink;
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + m.group(2) + m.group(3) + to));
        }
        m.appendTail(sb);
        // A shape with no fill is black: give the root the ink so those follow too.
        return sb.toString().replaceFirst("<svg\\b", "<svg fill=\"" + ink + "\"");
    }

    private static double luminance(int r, int g, int b) {
        return 0.2126 * channel(r) + 0.7152 * channel(g) + 0.0722 * channel(b);
    }

    private static double channel(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
