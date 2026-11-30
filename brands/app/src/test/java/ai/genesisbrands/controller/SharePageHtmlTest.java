package ai.genesisbrands.controller;

import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrand.Swatch;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharePageHtmlTest {

    private static String page(ClientBrand brand, String product) {
        return SharePageHtml.render("eng1", "evolved", "Acme", "Make it", "Evolved",
            "/thumb", "https://www.example.com/thumb", brand, product);
    }

    private static ClientBrand brand(String heading, String body, Swatch... swatches) {
        return new ClientBrand("Acme", "Make it", List.of(swatches), heading, body, null, null, "v1");
    }

    @Test
    void neutralPageHasNoBrandOverridesAndKeepsAbsoluteOgImage() {
        String html = page(null, null);
        assertFalse(html.contains("fonts.googleapis.com"));
        assertFalse(html.contains("@@"));
        assertTrue(html.contains("--sp-accent: #c8a97e"));
        assertTrue(html.contains("og:image\"       content=\"https://www.example.com/thumb\""));
    }

    @Test
    void usesOnePublicProductName() {
        String html = page(null, "Genesis Brands");
        assertFalse(html.contains("Genesis AI"));
        assertTrue(html.contains("created with Genesis Brands."));
        assertTrue(html.contains("Genesis Brands acts as your creative director"));
        assertTrue(html.contains("Created with Genesis Brands</div>"));
        assertTrue(page(null, " ").contains("Created with Genesis Brands</div>"));
    }

    @Test
    void productNameIsEscaped() {
        String html = page(null, "<b>100%</b>");
        assertTrue(html.contains("&lt;b&gt;100%&lt;/b&gt;"));
        assertFalse(html.contains("<b>100%</b>"));
    }

    @Test
    void brandPaletteAndFontsOverrideDefaults() {
        String html = page(brand("Playfair Display", "Inter",
            new Swatch("#1a2b3c", "primary"), new Swatch("#f4efe6", "neutral"),
            new Swatch("#8a3b12", "accent")), null);
        assertTrue(html.contains("--sp-bg: #f4efe6"));
        assertTrue(html.contains("--sp-fg: #1a2b3c"));
        assertTrue(html.contains("--sp-accent: #8a3b12"));
        assertTrue(html.contains("--sp-font-heading: 'Playfair Display'"));
        assertTrue(html.contains("fonts.googleapis.com/css2?family=Inter&family=Playfair+Display"));
    }

    @Test
    void unlistedOrMalformedFontsAreNotImported() {
        String html = page(brand("Nope Not A Font", "x';}</style><script>alert(1)</script>",
            new Swatch("#1a2b3c", "primary"), new Swatch("#f4efe6", "neutral")), null);
        assertFalse(html.contains("fonts.googleapis.com"));
        assertFalse(html.contains("Nope Not A Font"));
        assertFalse(html.contains("alert(1)"));
    }

    @Test
    void failingContrastKeepsDefaults() {
        // light grey on white: well under 4.5:1
        String html = page(brand(null, null,
            new Swatch("#cccccc", "primary"), new Swatch("#ffffff", "neutral")), null);
        assertFalse(html.contains("--sp-bg: #ffffff"));
        assertFalse(html.contains("--sp-fg: #cccccc"));
        assertTrue(html.contains("--sp-bg:   #0a0a0a"));
    }

    @Test
    void lowContrastAccentFallsBackToTextColour() {
        String css = SharePageHtml.brandCss(brand(null, null,
            new Swatch("#1a2b3c", "primary"), new Swatch("#f4efe6", "neutral"),
            new Swatch("#f0e8da", "accent")));
        assertTrue(css.contains("--sp-accent: #1a2b3c"));
    }

    @Test
    void invalidHexValuesAreIgnoredAndBrandValuesNeverInjected() {
        String css = SharePageHtml.brandCss(brand(null, null,
            new Swatch("red;} body{display:none", "primary"), new Swatch("#ffffff", "neutral")));
        assertTrue(css.isEmpty());
    }

    @Test
    void emptyBrandRendersLikeNeutral() {
        assertFalse(page(brand(null, null), null).contains("client"));
        assertTrue(SharePageHtml.brandCss(brand(null, null)).isEmpty());
    }
}
