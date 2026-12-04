package ai.genesisbrands.service;

import java.util.List;
import java.util.Map;

/**
 * A client's brand in the generic shape core theming and the renderer need: no tenant types.
 * {@code version} changes whenever the brand changes, so a stored theme variant can tell it is stale.
 */
public record ClientBrand(
    String name,
    String tagline,
    List<Swatch> palette,
    String headingFont,
    String bodyFont,
    String logoSvg,
    String logoUrl,
    String version,
    List<LogoVersion> logos
) {
    /** The 8-field shape, for brands with no logo family. */
    public ClientBrand(String name, String tagline, List<Swatch> palette, String headingFont, String bodyFont,
                       String logoSvg, String logoUrl, String version) {
        this(name, tagline, palette, headingFont, bodyFont, logoSvg, logoUrl, version, List.of());
    }

    /**
     * One version of the logo (horizontal, stacked, symbol, wordmark, icon, lockup) and its files.
     *
     * @param files       colour way (full, one, reversed...) → asset URL ({@code /api/assets/...}), full colour first
     * @param primary     this version is "the" logo: what "the logo" or "logo only" means
     * @param description what the version shows ("the name set as a wordmark, no separate symbol"), or null
     */
    public record LogoVersion(String key, Map<String, String> files, boolean primary, String description) {
        public LogoVersion {
            files = files == null ? Map.of() : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(files));
        }

        public LogoVersion(String key, Map<String, String> files) {
            this(key, files, false, null);
        }
    }

    /** The primary logo version, else the first, else null. */
    public LogoVersion primaryLogo() {
        return logos.stream().filter(LogoVersion::primary).findFirst().orElse(logos.isEmpty() ? null : logos.get(0));
    }

    /** {@code hex} is #rrggbb; {@code role} is a hint (primary, secondary, accent, neutral) or null. */
    public record Swatch(String hex, String role) {}

    public ClientBrand {
        palette = palette == null ? List.of() : List.copyOf(palette);
        logos = logos == null ? List.of() : List.copyOf(logos);
    }

    /** The named version, or null. */
    public LogoVersion logo(String key) {
        if (key == null) return null;
        return logos.stream().filter(v -> v.key().equalsIgnoreCase(key)).findFirst().orElse(null);
    }
}
