package ai.genesisbrands.agent.logo;

import java.util.List;
import java.util.Map;

/**
 * Every version of a direction's logo, each in its colour ways, as stored transparent PNGs. Made
 * deterministically from the logo and the visual identity ({@link LogoFamilyRenderer}), never by an
 * image model, and remade whenever either changes.
 *
 * @param primary  the key of the version that is "the" logo: {@link #LOCKUP} for a brand whose
 *                 logo was approved before families existed (its approved image stays primary),
 *                 {@link #HORIZONTAL} for a new brand when it has a symbol
 * @param versions in the order to show them, the primary first
 */
public record LogoFamily(String primary, List<Version> versions) {

    /** The image model's own lockup (symbol + wordmark as one picture). */
    public static final String LOCKUP = "lockup";
    public static final String HORIZONTAL = "horizontal";
    public static final String STACKED = "stacked";
    public static final String SYMBOL = "symbol";
    public static final String WORDMARK = "wordmark";
    /** The primary version with what the business does set beneath it ("Bakery"). */
    public static final String DESCRIPTOR = "descriptor";
    /** A square app icon; its ways are {@link #FULL} (512 px) and {@link #FAVICON} (32 px). */
    public static final String ICON = "icon";

    public static final String FULL = "full";
    public static final String ONE_COLOUR = "one";
    public static final String REVERSED = "reversed";
    public static final String FAVICON = "favicon";

    public LogoFamily {
        versions = versions == null ? List.of() : List.copyOf(versions);
    }

    /**
     * One version and its files.
     *
     * @param files colour way key → asset URL ({@code /api/assets/...}), full colour first
     */
    public record Version(String key, Map<String, String> files) {}

    public Version version(String key) {
        return versions.stream().filter(v -> v.key().equals(key)).findFirst().orElse(null);
    }
}
