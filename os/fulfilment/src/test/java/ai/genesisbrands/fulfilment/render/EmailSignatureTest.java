package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** An email signature is quiet whatever the agent chose; other kinds are left alone. */
class EmailSignatureTest {

    private static final Map<String, Object> LOUD = Map.of("variant", "edge", "background", "primary",
        "accent", "accent", "motif", "stripes", "headline", "Saulo Santos");

    @Test
    void aSignatureSitsOnThePaperWithNoBarPanelOrPattern() {
        Map<String, Object> m = DefaultLayoutRenderer.forKind("email-signature", LOUD);
        assertThat(m).containsEntry("variant", "minimal").containsEntry("background", "paper")
            .containsEntry("accent", "primary").containsEntry("motif", "none").containsEntry("headline", "Saulo Santos");

        String spec = "{\"trim\":{\"w\":600,\"h\":200,\"unit\":\"px\"},\"bleed\":0,\"safe\":12,\"layout\":\"card\"}";
        PrintSpec ps = PrintSpec.parse(spec, new com.fasterxml.jackson.databind.ObjectMapper());
        String html = LayoutComposer.compose(new LayoutComposer.Composition(ps, PageGeometry.of(ps, false), LayoutFamily.CARD,
            BrandTokens.sampleBrand(), LayoutContent.from(m), false, false, "sig", Decoration.PRINT));
        assertThat(html).doesNotContain("class=\"panelfill\"").contains("v-minimal");
    }

    @Test
    void theCatalogueSpellingIsASignatureToo() {
        assertThat(DefaultLayoutRenderer.forKind("EMAIL_SIGNATURE", LOUD)).containsEntry("variant", "minimal");
    }

    @Test
    void otherKindsKeepTheAgentsChoices() {
        assertThat(DefaultLayoutRenderer.forKind("business-card", LOUD)).isSameAs(LOUD);
    }
}
