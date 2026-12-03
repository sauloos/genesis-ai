package ai.genesisbrands.fulfilment.generation;

import java.util.Locale;

/**
 * Where a design request came from, and what the requester fixed in advance. Every product design
 * goes through the same pipeline ({@link AssetGenerationService}); the origin only tells the art
 * director how much freedom it has and what the client is trying to do.
 *
 * @param origin      who asked (see the constants)
 * @param logoVersion a logo version the requester pinned ("symbol", "stacked"...); null lets the
 *                    art director choose
 * @param colourway   a colour way the requester pinned ("full", "one", "reversed"); null lets the
 *                    art director choose
 */
public record ArtDirection(String origin, String logoVersion, String colourway) {

    /** The client picked a product in the Shop or on Home. */
    public static final String SHOP = "SHOP";
    /** The client asked the Consultant to make or change it. */
    public static final String CONSULTANT = "CONSULTANT";
    /** The client chose "Make something with this" on one logo version. */
    public static final String LOGO_VERSION = "LOGO_VERSION";
    /** Pre-designed for the client's package or plan when the brand was delivered. */
    public static final String KIT = "KIT";
    /** The brand changed and an existing product is redrawn. */
    public static final String REFRESH = "REFRESH";
    /** The client's own app or model asked through a connector. */
    public static final String CONNECTOR = "CONNECTOR";
    /** An admin tried an agent on the playground. */
    public static final String PLAYGROUND = "PLAYGROUND";

    public static final ArtDirection SHOP_DEFAULT = new ArtDirection(SHOP, null, null);

    public ArtDirection {
        origin = origin == null || origin.isBlank() ? SHOP : origin.trim().toUpperCase(Locale.ROOT);
        logoVersion = blankToNull(logoVersion);
        colourway = blankToNull(colourway);
    }

    public static ArtDirection of(String origin) {
        return new ArtDirection(origin, null, null);
    }

    public boolean pinnedLogo() {
        return logoVersion != null;
    }

    /** What the origin means for the art director, in one line. */
    String describe() {
        return switch (origin) {
            case CONSULTANT -> "The client is refining this with the Consultant: follow their words closely.";
            case LOGO_VERSION -> "The client started from one logo version and wants a product built around it.";
            case KIT -> "Pre-designed as part of the client's brand kit, before they asked: make it the obvious, "
                + "confident version of this product for this brand.";
            case REFRESH -> "The brand changed: redraw this product with the current brand, keeping its idea.";
            case CONNECTOR -> "Requested by the client's own app: follow the request as written.";
            case PLAYGROUND -> "An admin is testing the pipeline.";
            default -> "The client picked this product in the shop and may have written a direction.";
        };
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim().toLowerCase(Locale.ROOT);
    }
}
