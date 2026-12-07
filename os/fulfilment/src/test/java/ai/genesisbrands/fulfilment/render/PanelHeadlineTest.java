package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Designed content (and every panel of a folded cover) left without a headline shows none; only
 * a product laid out from the brand alone falls back to the brand name.
 */
class PanelHeadlineTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private String poster(String variant, boolean panel) {
        PrintSpec spec = PrintSpec.parse("{\"trim\":{\"w\":151,\"h\":216,\"unit\":\"mm\"},\"layout\":\"poster\"}", mapper);
        return LayoutComposer.compose(new LayoutComposer.Composition(spec, PageGeometry.of(spec, false), LayoutFamily.POSTER,
            BrandTokens.fromMap(Map.of("name", "Harbour Pine")), LayoutContent.from(Map.of("variant", variant, "showLogo", false)),
            false, false, "t", Decoration.PRINT, panel));
    }

    @Test
    void aPanelWithoutAHeadlineDoesNotRepeatTheBrandName() {
        for (String v : new String[]{"centered", "split", "headline-bottom"}) {
            assertThat(poster(v, true)).as(v).doesNotContain("class=\"hl\"");
            assertThat(poster(v, false)).as(v).contains("<div class=\"hl\">Harbour Pine</div>");
        }
    }

    @Test
    void onlyContentWithoutDesignFieldsFallsBackToTheName() {
        assertThat(LayoutContent.designed(Map.of("kitItemId", "k", "freeQty", 100, "colour", "white"))).isFalse();
        assertThat(LayoutContent.designed(Map.of())).isFalse();
        assertThat(LayoutContent.designed(null)).isFalse();
        assertThat(LayoutContent.designed(Map.of("variant", "centered"))).isTrue();
        assertThat(LayoutContent.designed(Map.of("faces", Map.of()))).isTrue();
        assertThat(LayoutContent.designed(FaceContent.brandSide())).isTrue();
    }

    @Test
    void theDesignerSetsTheLogoSizeWithinBounds() {
        assertThat(LayoutContent.from(Map.of("logoScale", 1.8)).logoScale()).isEqualTo(1.8);
        assertThat(LayoutContent.from(Map.of("logoScale", 9)).logoScale()).isEqualTo(LayoutContent.MAX_LOGO_SCALE);
        assertThat(LayoutContent.from(Map.of()).logoScale()).isEqualTo(1.0);
        assertThat(LayoutComposer.scaledLogos(".poster .logo{height:13cqmin}"))
            .isEqualTo(".poster .logo{height:min(100cqmin,calc(13cqmin * var(--logo-k,1)))}");
    }

    @Test
    void bracketedStandInsAreNeverPrinted() {
        LayoutContent c = LayoutContent.from(Map.of("headline", "Saulo [Surname]",
            "contact", Map.of("name", "Saulo [Surname]", "phone", "[phone]", "email", "saulo@onewaycoffee.com")));
        assertThat(c.headline()).isEqualTo("Saulo");
        assertThat(c.contact().phone()).isNull();
        assertThat(c.contact().email()).isEqualTo("saulo@onewaycoffee.com");
    }
}
