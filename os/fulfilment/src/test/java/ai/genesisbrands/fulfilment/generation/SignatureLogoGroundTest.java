package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.LayoutFamily;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.service.ClientBrand;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The logo's colour way is chosen for the ground the design is drawn on. An email signature is
 * always drawn on the paper colour, whatever ground the agent named, so a dark ground in the
 * agent's reply must not pick the reversed (white) logo.
 */
class SignatureLogoGroundTest {

    private static final ClientBrand BRAND = new ClientBrand("One Way Coffee", "The date is the proof.",
        List.of(new ClientBrand.Swatch("#8C2F1B", "primary"), new ClientBrand.Swatch("#F2EBE0", "paper")),
        "Archivo", "IBM Plex Mono", null, null, "v1",
        List.of(new ClientBrand.LogoVersion("wordmark",
            Map.of("full", "/api/assets/full.png", "reversed", "/api/assets/rev.png"), true, null)));

    private static final PrintSpec SPEC = PrintSpec.parse(
        "{\"trim\":{\"w\":600,\"h\":200,\"unit\":\"px\"},\"bleed\":0,\"safe\":12,\"layout\":\"card\"}", new ObjectMapper());

    private static final Map<String, Object> DARK = Map.of("variant", "split", "background", "primary", "headline", "Saulo Santos");

    @Test
    void aSignatureKeepsTheDarkLogoWhateverGroundTheAgentNamed() {
        ProductArtDirector.ArtBrief art = new ProductArtDirector.ArtBrief("", "wordmark", "full", "", List.of(), Map.of());
        ProductArtDirector.ArtBrief out = AssetGenerationService.groundedLogo(art, BRAND, BrandTokens.from(BRAND), SPEC,
            LayoutFamily.CARD, DARK, "email-signature");
        assertThat(out.colourway()).isEqualTo("full");
    }

    @Test
    void anotherKindOnADarkGroundStillTakesTheReversedLogo() {
        ProductArtDirector.ArtBrief art = new ProductArtDirector.ArtBrief("", "wordmark", "full", "", List.of(), Map.of());
        ProductArtDirector.ArtBrief out = AssetGenerationService.groundedLogo(art, BRAND, BrandTokens.from(BRAND), SPEC,
            LayoutFamily.CARD, DARK, "business-card");
        assertThat(out.colourway()).isEqualTo("reversed");
    }
}
