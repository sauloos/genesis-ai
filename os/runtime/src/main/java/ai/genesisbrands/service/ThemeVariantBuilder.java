package ai.genesisbrands.service;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure derivation of a client's {@code --theme-*} overrides from a base theme's CSS and a
 * {@link ClientBrand}. Every colour pair that puts text on a background must pass WCAG AA;
 * a failing pair keeps the base theme's value (the override is simply left out).
 */
public final class ThemeVariantBuilder {

    public static final double AA_TEXT = 4.5;
    public static final double AA_NON_TEXT = 3.0;
    static final String DEFAULT_BG = "#fafafa";

    private static final Pattern HEX = Pattern.compile("^#[0-9a-fA-F]{6}$");
    private static final Pattern FONT_NAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9 ]{1,38}$");
    private static final Pattern BODY_BG = Pattern.compile("--theme-body-bg\\s*:\\s*(#[0-9a-fA-F]{6})\\s*;");

    private static final Set<String> KNOWN_FONTS = loadFonts();

    private ThemeVariantBuilder() {}

    /** Ordered overrides: token name to value. Empty when nothing in the brand is usable. */
    public static Map<String, String> deriveTokens(String baseCss, ClientBrand brand) {
        Map<String, String> out = new LinkedHashMap<>();
        String bg = baseBodyBg(baseCss);

        String primary = pick(brand, "primary", "accent", "secondary");
        if (primary != null && contrast(primary, bg) >= AA_TEXT) {
            out.put("--theme-accent", primary);
            out.put("--theme-link-color", primary);
            out.put("--theme-link-color-hover", primary);
            out.put("--theme-accent-muted", "color-mix(in srgb, " + primary + " 14%, transparent)");
            out.put("--theme-accent-border", "color-mix(in srgb, " + primary + " 40%, transparent)");
        }
        String focus = pick(brand, "accent", "primary", "secondary");
        if (focus != null && contrast(focus, bg) >= AA_NON_TEXT) {
            out.put("--theme-input-border-focus", focus);
        }
        String neutral = pick(brand, "neutral");
        if (neutral != null && contrast(neutral, bg) >= AA_TEXT) {
            out.put("--theme-text-primary", neutral);
        }
        String heading = fontStack(brand.headingFont());
        String body = fontStack(brand.bodyFont());
        if (heading != null) out.put("--theme-font-heading", heading);
        if (body != null) out.put("--theme-font-body", body);
        return out;
    }

    /** Google Fonts imports for validated families, the base CSS, then one {@code :root} override block. */
    public static String compose(String baseCss, ClientBrand brand) {
        Map<String, String> tokens = deriveTokens(baseCss, brand);
        StringBuilder sb = new StringBuilder();
        Set<String> families = new TreeSet<>();
        String h = knownFont(brand.headingFont());
        String b = knownFont(brand.bodyFont());
        if (h != null) families.add(h);
        if (b != null) families.add(b);
        if (!families.isEmpty()) {
            sb.append("@import url('https://fonts.googleapis.com/css2?");
            families.forEach(f -> sb.append("family=").append(f.replace(' ', '+')).append("&"));
            sb.append("display=swap');\n");
        }
        sb.append(baseCss == null ? "" : baseCss).append("\n");
        if (!tokens.isEmpty()) {
            sb.append("\n/* client brand overrides */\n:root {\n");
            tokens.forEach((k, v) -> sb.append("  ").append(k).append(": ").append(v).append(";\n"));
            sb.append("}\n");
        }
        return sb.toString();
    }

    /** The validated Google Fonts family name, or null when the font is unknown or malformed. */
    public static String knownFont(String name) {
        if (name == null) return null;
        String n = name.trim();
        if (!FONT_NAME.matcher(n).matches()) return null;
        for (String f : KNOWN_FONTS) {
            if (f.equalsIgnoreCase(n)) return f;
        }
        return null;
    }

    private static String fontStack(String name) {
        String f = knownFont(name);
        return f == null ? null : "'" + f + "', sans-serif";
    }

    private static String pick(ClientBrand brand, String... roles) {
        for (String role : roles) {
            for (ClientBrand.Swatch s : brand.palette()) {
                if (s != null && s.hex() != null && HEX.matcher(s.hex()).matches()
                    && role.equalsIgnoreCase(s.role())) {
                    return s.hex().toLowerCase(Locale.ROOT);
                }
            }
        }
        return null;
    }

    static String baseBodyBg(String baseCss) {
        if (baseCss == null) return DEFAULT_BG;
        Matcher m = BODY_BG.matcher(baseCss);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : DEFAULT_BG;
    }

    /** WCAG 2.x contrast ratio between two #rrggbb colours. */
    public static double contrast(String a, String b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(String hex) {
        int rgb = Integer.parseInt(hex.substring(1), 16);
        return 0.2126 * lin((rgb >> 16) & 255) + 0.7152 * lin((rgb >> 8) & 255) + 0.0722 * lin(rgb & 255);
    }

    private static double lin(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    private static Set<String> loadFonts() {
        Set<String> fonts = new TreeSet<>();
        try (InputStream in = ThemeVariantBuilder.class.getResourceAsStream("/themes-google-fonts.txt")) {
            if (in != null) {
                new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                    .map(String::trim).filter(l -> !l.isEmpty() && !l.startsWith("#")).forEach(fonts::add);
            }
        } catch (IOException ignored) {
            // an empty catalog just means every font falls back to the base theme's
        }
        return fonts;
    }
}
