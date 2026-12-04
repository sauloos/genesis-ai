package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.service.ClientBrand;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The brand values a layout uses, in the generic {@code brandTokens} map shape that
 * {@link ai.genesisbrands.fulfilment.LayoutRenderer.RenderRequest} carries. Every value is
 * validated here, so the composer can drop it into CSS without further escaping: colours are
 * {@code #rrggbb} and font names hold only letters, digits, spaces and hyphens.
 * <p>
 * Map keys: {@code name}, {@code tagline}, {@code primary}, {@code secondary}, {@code accent},
 * {@code neutral}, {@code paper}, {@code headingFont}, {@code bodyFont}, {@code logoSvg},
 * {@code logoDataUri}, {@code logoUrl}, {@code sample}.
 */
public record BrandTokens(String name, String tagline, String primary, String secondary, String accent,
                          String neutral, String paper, String headingFont, String bodyFont,
                          String logoSvg, String logoDataUri, String logoUrl, boolean sample) {

    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern FONT = Pattern.compile("[A-Za-z0-9 \\-]{1,60}");
    private static final Pattern DATA_URI = Pattern.compile("data:image/(png|jpeg|webp|svg\\+xml);base64,[A-Za-z0-9+/=]+");

    public BrandTokens {
        name = clean(name, "Your Brand", 80);
        tagline = clean(tagline, "", 160);
        primary = hex(primary, "#1f3a5f");
        secondary = hex(secondary, primary);
        accent = hex(accent, "#e07a3f");
        neutral = hex(neutral, "#2b2b2b");
        paper = hex(paper, "#ffffff");
        headingFont = font(headingFont, "Inter");
        bodyFont = font(bodyFont, headingFont);
        logoSvg = logoSvg == null || logoSvg.isBlank() ? null : SvgSanitizer.sanitize(logoSvg);
        logoDataUri = logoDataUri != null && DATA_URI.matcher(logoDataUri).matches() ? logoDataUri : null;
    }

    /** A fixed sample brand for Playground runs with no client. */
    public static BrandTokens sampleBrand() {
        String logo = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 120 120\">"
            + "<circle cx=\"60\" cy=\"60\" r=\"54\" fill=\"#1f5c4a\"/>"
            + "<path d=\"M34 74 C48 40, 72 40, 86 74\" stroke=\"#f2c14e\" stroke-width=\"10\" fill=\"none\" stroke-linecap=\"round\"/>"
            + "<circle cx=\"60\" cy=\"44\" r=\"9\" fill=\"#f2c14e\"/></svg>";
        return new BrandTokens("Harbour & Pine", "Slow-roasted coffee, by the water", "#1f5c4a", "#7fa99b",
            "#f2c14e", "#22302b", "#fbf8f1", "Fraunces", "Inter", logo, null, null, true);
    }

    /**
     * Tokens from a client's brand. Palette roles are honoured first, then unassigned swatches
     * fill the remaining roles in order. The logo URL is kept for the caller to resolve into
     * {@link #logoDataUri()}.
     */
    public static BrandTokens from(ClientBrand b) {
        Map<String, String> roles = new LinkedHashMap<>();
        List<String> rest = new ArrayList<>();
        for (ClientBrand.Swatch s : b.palette()) {
            if (s == null || s.hex() == null || !HEX.matcher(s.hex()).matches()) continue;
            String role = s.role() == null ? "" : s.role().trim().toLowerCase(Locale.ROOT);
            if (List.of("primary", "secondary", "accent", "neutral", "paper", "background").contains(role)
                && !roles.containsKey(role)) {
                roles.put(role.equals("background") ? "paper" : role, s.hex());
            } else {
                rest.add(s.hex());
            }
        }
        for (String role : List.of("primary", "secondary", "accent", "neutral")) {
            if (!roles.containsKey(role) && !rest.isEmpty()) roles.put(role, rest.remove(0));
        }
        String paper = roles.get("paper");
        if (paper == null) {
            // A very light palette colour makes a warmer paper than plain white.
            paper = b.palette().stream().map(ClientBrand.Swatch::hex).filter(h -> h != null && HEX.matcher(h).matches())
                .filter(h -> Colours.luminance(h) > 0.85).findFirst().orElse("#ffffff");
        }
        return new BrandTokens(displayName(b.name()), b.tagline(), roles.get("primary"), roles.get("secondary"),
            roles.get("accent"), roles.get("neutral"), paper, b.headingFont(), b.bodyFont(),
            b.logoSvg(), null, b.logoUrl(), false);
    }

    private static final Pattern LEGAL_SUFFIX = Pattern.compile(
        "(?i)[\\s,]+(ltd\\.?|limited|llc|l\\.l\\.c\\.|inc\\.?|incorporated|plc|gmbh|corp\\.?|corporation|"
            + "pty\\.?\\s+ltd\\.?|pty|s\\.?a\\.?|s\\.?l\\.?|b\\.?v\\.?|lda\\.?|ltda\\.?|s\\.?r\\.?l\\.?|llp|lp)$");

    /**
     * The name a brand shows on its products: the registered name without its legal form
     * ("One Way Coffee LTD" shows as "One Way Coffee"). A name that is only a legal form is kept.
     */
    public static String displayName(String name) {
        if (name == null) return null;
        String n = name.trim();
        for (int i = 0; i < 2; i++) {
            String cut = LEGAL_SUFFIX.matcher(n).replaceFirst("").trim();
            if (cut.isEmpty() || cut.equals(n)) break;
            n = cut;
        }
        return n;
    }

    /** This brand with a resolved raster logo. */
    public BrandTokens withLogoDataUri(String dataUri) {
        return new BrandTokens(name, tagline, primary, secondary, accent, neutral, paper, headingFont, bodyFont,
            logoSvg, dataUri, logoUrl, sample);
    }

    /** True when there is a logo to place (inline SVG or a raster data URI). */
    public boolean hasLogo() {
        return logoSvg != null || logoDataUri != null;
    }

    /** The colour for a role name, falling back to paper. */
    public String colour(String role) {
        if (role == null) return paper;
        return switch (role.trim().toLowerCase(Locale.ROOT)) {
            case "primary" -> primary;
            case "secondary" -> secondary;
            case "accent" -> accent;
            case "neutral", "dark" -> neutral;
            default -> paper;
        };
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("tagline", tagline);
        m.put("primary", primary);
        m.put("secondary", secondary);
        m.put("accent", accent);
        m.put("neutral", neutral);
        m.put("paper", paper);
        m.put("headingFont", headingFont);
        m.put("bodyFont", bodyFont);
        if (logoSvg != null) m.put("logoSvg", logoSvg);
        if (logoDataUri != null) m.put("logoDataUri", logoDataUri);
        if (logoUrl != null) m.put("logoUrl", logoUrl);
        m.put("sample", sample);
        return m;
    }

    /** Reads a {@code brandTokens} map; missing or invalid values take defaults. */
    public static BrandTokens fromMap(Map<String, Object> m) {
        if (m == null || m.isEmpty()) return sampleBrand();
        return new BrandTokens(str(m, "name"), str(m, "tagline"), str(m, "primary"), str(m, "secondary"),
            str(m, "accent"), str(m, "neutral"), str(m, "paper"), str(m, "headingFont"), str(m, "bodyFont"),
            str(m, "logoSvg"), str(m, "logoDataUri"), str(m, "logoUrl"), Boolean.TRUE.equals(m.get("sample")));
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? null : v.toString();
    }

    private static String hex(String v, String fallback) {
        return v != null && HEX.matcher(v.trim()).matches() ? v.trim().toLowerCase(Locale.ROOT) : fallback;
    }

    private static String font(String v, String fallback) {
        String f = fontFamily(v);
        return f == null ? fallback : f;
    }

    private static final Pattern WEIGHT_WORDS = Pattern.compile(
        "(?i)\\s+(thin|hairline|extra\\s*light|ultra\\s*light|light|regular|book|normal|medium|semi\\s*bold|demi\\s*bold|"
            + "extra\\s*bold|ultra\\s*bold|bold|black|heavy|italic|condensed|expanded|extended)$");

    /**
     * The font family a Google Fonts URL can name, from what a brief writes: the first family of a
     * stack, without quotes, a parenthetical ("Archivo (Black/Expanded)") or trailing weight and
     * width words ("Inter Bold"). Null when nothing usable is left.
     */
    public static String fontFamily(String v) {
        if (v == null) return null;
        String f = v.split(",")[0].replace("'", "").replace("\"", "");
        f = f.replaceAll("\\([^)]*\\)?", " ").replaceAll("\\s+", " ").trim();
        for (int i = 0; i < 3; i++) {
            String cut = WEIGHT_WORDS.matcher(f).replaceFirst("").trim();
            if (cut.isEmpty() || cut.equals(f)) break;
            f = cut;
        }
        return !f.isEmpty() && FONT.matcher(f).matches() ? f : null;
    }

    private static String clean(String v, String fallback, int max) {
        if (v == null || v.isBlank()) return fallback;
        String s = v.replaceAll("[\\p{Cntrl}]", " ").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
