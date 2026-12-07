package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How the layout meets a product's shape: a card's picture is its trim, a mug's wrap keeps to the
 * front, a pull-up banner uses its height, and the name is not set again beside a logo.
 */
class ProductShapesTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private static final String LOGO = "<svg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 10 2'><rect width='10' height='2'/></svg>";

    private String compose(String specJson, LayoutFamily family, Map<String, Object> content) {
        PrintSpec spec = PrintSpec.parse(specJson, mapper);
        return LayoutComposer.compose(new LayoutComposer.Composition(spec, PageGeometry.of(spec, false), family,
            BrandTokens.fromMap(Map.of("name", "One Way Coffee", "logoSvg", LOGO)), LayoutContent.from(content),
            false, false, "t", Decoration.PRINT, true));
    }

    @Test
    void aCardsPictureIsItsTrimWithoutTheCropMarks() {
        PrintSpec card = PrintSpec.parse("{\"trim\":{\"w\":85,\"h\":55,\"unit\":\"mm\"},\"bleed\":3,\"layout\":\"card\"}", mapper);
        PageGeometry print = PageGeometry.of(card, false);
        assertThat(print.marks()).isTrue();
        assertThat(DefaultLayoutRenderer.previewRegion(print, false)).isEqualTo(print.trim());
        PageGeometry proof = PageGeometry.of(card, true);
        assertThat(DefaultLayoutRenderer.previewRegion(proof, true)).isEqualTo(proof.page());
    }

    @Test
    void aMugWrapKeepsToTheFrontAndPrintsNoPaper() {
        String html = compose("{\"trim\":{\"w\":229,\"h\":95,\"unit\":\"mm\"},\"layout\":\"mark\","
            + "\"printAreas\":[{\"key\":\"wrap\",\"x\":0,\"y\":0,\"w\":229,\"h\":95,\"circumference\":258}]}",
            LayoutFamily.MARK, Map.of("variant", "logo-and-tagline", "tagline", "The date is the proof."));
        // A third of 258 mm is 86 mm, centred: (229 - 86) / 2 = 71.5 mm each side.
        assertThat(html).contains(".safe{left:71.5mm;right:71.5mm}");
        assertThat(html).doesNotContain(" wide ");
        assertThat(html).contains("overflow:hidden;background:transparent");
        // A background the designer chose still prints.
        String dark = compose("{\"trim\":{\"w\":229,\"h\":95,\"unit\":\"mm\"},\"layout\":\"mark\","
            + "\"printAreas\":[{\"key\":\"wrap\",\"x\":0,\"y\":0,\"w\":229,\"h\":95,\"circumference\":258}]}",
            LayoutFamily.MARK, Map.of("variant", "logo", "background", "primary"));
        assertThat(dark).contains("overflow:hidden;background:var(--bg)");
    }

    @Test
    void aMugPictureIsSeeThroughUnlessTheDesignerChoseABackground() {
        PrintSpec mug = PrintSpec.parse("{\"trim\":{\"w\":229,\"h\":95,\"unit\":\"mm\"},\"layout\":\"mark\","
            + "\"printAreas\":[{\"key\":\"wrap\",\"x\":0,\"y\":0,\"w\":229,\"h\":95,\"circumference\":258}]}", mapper);
        assertThat(LayoutComposer.transparent(mug, LayoutContent.from(Map.of("variant", "logo")))).isTrue();
        assertThat(LayoutComposer.transparent(mug, LayoutContent.from(Map.of("variant", "logo", "background", "paper")))).isTrue();
        assertThat(LayoutComposer.transparent(mug, LayoutContent.from(Map.of("variant", "logo", "background", "primary")))).isFalse();
        PrintSpec flyer = PrintSpec.parse("{\"trim\":{\"w\":148,\"h\":210,\"unit\":\"mm\"},\"layout\":\"poster\"}", mapper);
        assertThat(LayoutComposer.transparent(flyer, LayoutContent.from(Map.of("variant", "centered")))).isFalse();
    }

    @Test
    void aDateFormatLeftAsAPlaceholderIsDropped() {
        LayoutContent c = LayoutContent.from(Map.of("variant", "centered", "headline", "Fresh every Monday",
            "subhead", "Roasted: DD.MM.YY"));
        assertThat(c.subhead()).isNull();
        assertThat(c.headline()).isEqualTo("Fresh every Monday");
    }

    @Test
    void aMadeUpContactIsLeftOff() {
        LayoutContent c = LayoutContent.from(Map.of("variant", "centered", "contact", Map.of(
            "name", "One Way Coffee", "phone", "+44 0000 000000", "email", "hello@yourbrand.com",
            "web", "onewaycoffee.co.uk")));
        assertThat(c.contact().phone()).isNull();
        assertThat(c.contact().email()).isNull();
        assertThat(c.contact().web()).isEqualTo("onewaycoffee.co.uk");
        assertThat(LayoutContent.realPhone("020 7000 0000")).isEqualTo("020 7000 0000");
        assertThat(LayoutContent.realPhone("+1 555 XXX XXXX")).isNull();
        assertThat(LayoutContent.realContact("hello@example.com")).isNull();
        assertThat(LayoutContent.realContact("saulo@onewaycoffee.co.uk")).isEqualTo("saulo@onewaycoffee.co.uk");
    }

    @Test
    void aBigPosterKeepsItsWordsOffTheEdge() {
        // A3: 6% of 297 mm is 17.82 mm, less the safe inset.
        String a3 = compose("{\"trim\":{\"w\":297,\"h\":420,\"unit\":\"mm\"},\"safe\":5,\"layout\":\"poster\"}",
            LayoutFamily.POSTER, Map.of("variant", "centered-left", "headline", "Fresh every Monday"));
        assertThat(a3).contains(".safe{padding:12.82mm}");
        String split = compose("{\"trim\":{\"w\":297,\"h\":420,\"unit\":\"mm\"},\"safe\":5,\"layout\":\"poster\"}",
            LayoutFamily.POSTER, Map.of("variant", "split", "headline", "Fresh every Monday"));
        assertThat(split).doesNotContain(".safe{padding:");
    }

    @Test
    void aLongPosterHeadlineRunsPastThePanelInTwoColours() {
        String purpose = "We lead people out of bad coffee they do not know is bad, and keep every cup honest to what the bean actually is.";
        String html = compose("{\"trim\":{\"w\":297,\"h\":420,\"unit\":\"mm\"},\"safe\":5,\"layout\":\"poster\"}",
            LayoutFamily.POSTER, Map.of("variant", "split", "headline", purpose, "subhead", "The date is the proof."));
        // an upright split runs a long headline on past its panel, its colour changing at the edge
        assertThat(html).contains("<div class=\"hl\" style=\"--hl-k:0.9\">");
        assertThat(html).contains(".a .hl{background:linear-gradient(to bottom,var(--panel-ink) 199.5mm,var(--head) 199.5mm) fixed");
        PrintSpec a3 = PrintSpec.parse("{\"trim\":{\"w\":297,\"h\":420,\"unit\":\"mm\"},\"safe\":5,\"layout\":\"poster\"}", mapper);
        String branded = LayoutComposer.compose(new LayoutComposer.Composition(a3, PageGeometry.of(a3, false), LayoutFamily.POSTER,
            BrandTokens.fromMap(Map.of("name", "One Way Coffee", "logoSvg", LOGO, "primary", "#15140f", "secondary", "#c9cfc4",
                "accent", "#1e3a2b", "paper", "#f2ebe0", "neutral", "#8a8a80")),
            LayoutContent.from(Map.of("variant", "split", "headline", purpose, "subhead", "The date is the proof.",
                "motif", "stripes", "background", "paper")), false, false, "t", Decoration.PRINT, true));
        assertThat(branded).contains("--hl-k:").contains("background-clip:text");
        // the logo's colour way suits the page, so it sits on the page half, not the panel
        assertThat(html.indexOf("class=\"logo\"")).isGreaterThan(html.indexOf("<div class=\"b\">"));
        assertThat(LayoutComposer.headlineScale("The date is the proof.")).isEqualTo(1);
        assertThat(LayoutComposer.headlineScale("Ordered today, roasted tomorrow, at your door.")).isEqualTo(0.72);
    }

    @Test
    void theLogoTakesTheColourWayItsGroundCallsFor() {
        BrandTokens t = BrandTokens.fromMap(Map.of("name", "One Way Coffee", "primary", "#15140f", "secondary", "#1e3a2b",
            "paper", "#f2ebe0"));
        java.util.Set<String> files = java.util.Set.of("full", "one", "reversed");
        // a split poster's logo sits on the page; a dark green page takes the reversed logo
        String green = LayoutComposer.logoGround(t, LayoutFamily.POSTER,
            LayoutContent.from(Map.of("variant", "split", "background", "secondary")));
        assertThat(green).isEqualTo("#1e3a2b");
        assertThat(LayoutComposer.colourwayOn(files, "full", green)).isEqualTo("reversed");
        assertThat(LayoutComposer.colourwayOn(files, "reversed", "#f2ebe0")).isEqualTo("full");
        assertThat(LayoutComposer.colourwayOn(files, "full", "#f2ebe0")).isEqualTo("full");
        assertThat(LayoutComposer.colourwayOn(java.util.Set.of("full"), "full", green)).isEqualTo("full");
        // a split card sets its logo on the panel
        assertThat(LayoutComposer.logoGround(t, LayoutFamily.CARD, LayoutContent.from(Map.of("variant", "split"))))
            .isEqualTo("#15140f");
    }

    @Test
    void aPullUpBannerSpreadsItsMessageDownItsHeight() {
        String html = compose("{\"trim\":{\"w\":850,\"h\":2000,\"unit\":\"mm\"},\"layout\":\"poster\"}",
            LayoutFamily.POSTER, Map.of("variant", "centered-left", "headline", "The date is the proof.",
                "contact", Map.of("website", "onewaycoffee.co.uk")));
        assertThat(html).contains(" tall ");
        assertThat(html).contains("<div class=\"grow\"></div><div class=\"hl\">The date is the proof.</div>");
    }

    @Test
    void theNameIsNotSetAgainBesideALogoThatCarriesIt() {
        String spec = "{\"trim\":{\"w\":148,\"h\":210,\"unit\":\"mm\"},\"layout\":\"poster\"}";
        assertThat(compose(spec, LayoutFamily.POSTER, Map.of("variant", "centered", "headline", "One Way  coffee")))
            .doesNotContain("class=\"hl\"");
        assertThat(compose(spec, LayoutFamily.POSTER, Map.of("variant", "centered", "headline", "One Way Coffee", "showLogo", false)))
            .contains("<div class=\"hl\">One Way Coffee</div>");
        assertThat(compose(spec, LayoutFamily.POSTER, Map.of("variant", "centered", "headline", "Fresh every Monday")))
            .contains("<div class=\"hl\">Fresh every Monday</div>");
    }
}
