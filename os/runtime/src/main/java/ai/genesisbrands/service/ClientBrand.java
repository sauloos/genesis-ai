package ai.genesisbrands.service;

import java.util.List;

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
    String version
) {
    /** {@code hex} is #rrggbb; {@code role} is a hint (primary, secondary, accent, neutral) or null. */
    public record Swatch(String hex, String role) {}

    public ClientBrand {
        palette = palette == null ? List.of() : List.copyOf(palette);
    }
}
