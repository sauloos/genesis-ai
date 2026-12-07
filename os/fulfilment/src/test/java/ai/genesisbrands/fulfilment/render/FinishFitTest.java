package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Layouts that keep to what the product and its finish can hold. */
class FinishFitTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static String compose(String specJson, LayoutFamily family, Map<String, Object> content) {
        PrintSpec spec = PrintSpec.parse(specJson, JSON);
        return LayoutComposer.compose(new LayoutComposer.Composition(spec, PageGeometry.of(spec, false), family,
            BrandTokens.sampleBrand(), LayoutContent.from(content), false, false, "t", Decoration.of(specJson)));
    }

    private static String mark(String trim, String extra, String variant, String subhead) {
        String spec = "{\"trim\":" + trim + ",\"bleed\":0,\"transparent\":true,\"layout\":\"mark\"" + extra + "}";
        return compose(spec, LayoutFamily.MARK, subhead == null ? Map.of("variant", variant) : Map.of("variant", variant, "subhead", subhead));
    }

    @Test
    void aBadgeOnAPenBarrelKeepsOnlyTheLogo() {
        String html = mark("{\"w\":50,\"h\":7}", "", "badge", "The date is the proof.");
        assertThat(html).doesNotContain("class=\"wm\"").doesNotContain("class=\"tag\"");
        // a roomy badge keeps its words
        assertThat(mark("{\"w\":80,\"h\":80}", "", "badge", "The date is the proof.")).contains("class=\"wm\"").contains("class=\"tag\"");
    }

    @Test
    void stitchedWordsThatCannotFitAreLeftOut() {
        String beanie = mark("{\"w\":60,\"h\":40}", ",\"decoration\":\"embroidery\"", "logo-and-wordmark", "The date is the proof.");
        assertThat(beanie).doesNotContain("class=\"tag\"");
        String pen = mark("{\"w\":45,\"h\":8}", ",\"decoration\":\"embroidery\"", "logo-and-tagline", "The date is the proof.");
        assertThat(pen).doesNotContain("class=\"tag\"");
        String chest = mark("{\"w\":100,\"h\":100}", ",\"decoration\":\"embroidery\"", "wordmark", null);
        assertThat(chest).contains(">Harbour &amp; Pine<");
    }

    @Test
    void anEmbroideredLogoFillsTheStitchFieldAPrintKeepsItsMargin() {
        String cap = "{\"trim\":{\"w\":102,\"h\":44,\"unit\":\"mm\"},\"bleed\":0,\"layout\":\"mark\",\"decoration\":\"embroidery\"}";
        PrintSpec spec = PrintSpec.parse(cap, JSON);
        PageGeometry g = DefaultLayoutRenderer.geometry(spec, Decoration.of(cap), cap, false, JSON);
        assertThat(g.safe()).isCloseTo(0.5, within(1e-9));
        assertThat(g.safeArea().h()).isCloseTo(43, within(1e-9));
        String html = LayoutComposer.compose(new LayoutComposer.Composition(spec, g, LayoutFamily.MARK,
            BrandTokens.sampleBrand(), LayoutContent.from(Map.of("variant", "logo")), false, false, "t", Decoration.of(cap)));
        assertThat(html).contains(".emb .mark.v-logo .logo{height:min(100cqmin,calc(100cqmin * var(--logo-k,1)))}");

        String printed = cap.replace(",\"decoration\":\"embroidery\"", "");
        PrintSpec ps = PrintSpec.parse(printed, JSON);
        assertThat(DefaultLayoutRenderer.geometry(ps, Decoration.of(printed), printed, false, JSON).safe()).isCloseTo(3, within(1e-9));
        // a spec that sets its own inset keeps it, stitched or not
        String own = cap.replace("\"bleed\":0", "\"bleed\":0,\"safe\":2");
        assertThat(DefaultLayoutRenderer.geometry(PrintSpec.parse(own, JSON), Decoration.of(own), own, false, JSON).safe()).isCloseTo(2, within(1e-9));
    }

    @Test
    void wordsFitByGreedyWrap() {
        assertThat(LayoutComposer.Fit.lines("One Way Coffee", 1, 20)).isEqualTo(1);
        assertThat(LayoutComposer.Fit.lines("One Way Coffee", 1, 8)).isEqualTo(2);
        assertThat(LayoutComposer.Fit.lines("Unbreakable", 1, 8)).isEqualTo(99);
    }

    @Test
    void anEngravedTwoToneLogoKeepsItsKnockout() {
        String eng = mark("{\"w\":40,\"h\":20}", ",\"decoration\":\"engraving\"", "logo", null);
        assertThat(eng).contains("class=\"page eng\"").contains("id=\"eng-knock\"");
        assertThat(mark("{\"w\":40,\"h\":20}", "", "logo", null)).doesNotContain("eng-knock");
        assertThat(LogoTones.mixedSvg("<svg><circle fill=\"#ffffff\"/></svg>")).isFalse();
        assertThat(LogoTones.mixedSvg("<svg><circle fill=\"#4a2c1a\"/><path fill=\"#f3e9d2\"/></svg>")).isTrue();
    }

    @Test
    void aSplitPosterInLandscapeIsARow() {
        String spec = "{\"trim\":{\"w\":297,\"h\":210}}";
        assertThat(compose(spec, LayoutFamily.POSTER, Map.of("variant", "split", "headline", "Hi")))
            .contains("landscape").contains(".poster.landscape.v-split{flex-direction:row}");
        assertThat(compose("{\"trim\":{\"w\":210,\"h\":297}}", LayoutFamily.POSTER, Map.of("variant", "split", "headline", "Hi")))
            .doesNotContain("safe poster landscape");
    }

    @Test
    void anEdgeCardsContentClearsItsBar() {
        // a 148 mm postcard's bar is about 8.9 mm wide; content starts at the 3 mm safe line
        String html = compose("{\"trim\":{\"w\":148,\"h\":105}}", LayoutFamily.CARD, Map.of("variant", "edge", "headline", "Hi"));
        assertThat(html).containsPattern("class=\"main\" style=\"padding-left:(\\d+\\.?\\d*)mm\"");
        assertThat(html).doesNotContain("class=\"main\" style=\"padding-left:0mm\"");
    }

    @Test
    void aBandedDocumentsBandFollowsItsHeader() {
        String html = compose("{\"trim\":{\"w\":210,\"h\":297}}", LayoutFamily.DOCUMENT, Map.of("variant", "banded", "headline", "Invoice"));
        assertThat(html).contains(".document.v-banded header::before").doesNotContain("class=\"panelfill\"");
    }

    @Test
    void theDefaultSafeZoneShrinksOnANarrowProduct() {
        assertThat(PrintSpec.parse("{\"trim\":{\"w\":50,\"h\":7}}", JSON).safe()).isCloseTo(0.84, within(0.001));
        assertThat(PrintSpec.parse("{\"trim\":{\"w\":85,\"h\":55}}", JSON).safe()).isEqualTo(3.0);
    }
}
