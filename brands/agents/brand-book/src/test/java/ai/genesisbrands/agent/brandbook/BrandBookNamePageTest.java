package ai.genesisbrands.agent.brandbook;

import ai.genesisbrands.agent.copy.CopyOutput;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BrandBookNamePageTest {

    private static final String HTML = "<p>a</p>\n<!-- NAME-PAGE -->\n<section>{{NAME_SYSTEM_HTML}}</section>\n<!-- /NAME-PAGE -->\n<p>b</p>";

    @Test
    void namePageIsKeptWithoutMarkersOrRemovedWhole() {
        assertThat(BrandBookTemplateRenderer.namePage(HTML, true))
            .contains("<section>{{NAME_SYSTEM_HTML}}</section>").doesNotContain("NAME-PAGE");
        assertThat(BrandBookTemplateRenderer.namePage(HTML, false))
            .isEqualTo("<p>a</p>\n<p>b</p>");
    }

    @Test
    void ladderShowsTheLegalNameOnlyWhenItDiffers() {
        CopyOutput.NameSystem n = new CopyOutput.NameSystem(List.of(), "Family Bakery", null, "recommended", "Hearth Bakery Ltd");
        String html = BrandBookTemplateRenderer.buildNameSystemHtml("Hearth", n);
        assertThat(html).contains("Hearth<small>Family Bakery</small>", "Hearth Family Bakery", "Hearth Bakery Ltd", "is-legal");
        assertThat(BrandBookTemplateRenderer.buildNameSystemHtml("Hearth", n.withLegalName("hearth"))).doesNotContain("is-legal");
        assertThat(BrandBookTemplateRenderer.buildNameSystemHtml("Hearth", null)).isEmpty();
        assertThat(BrandBookTemplateRenderer.buildNameSystemHtml("<Hearth>", n)).contains("&lt;Hearth&gt;");
    }

    @Test
    void everyTemplateCarriesTheNamePage() throws Exception {
        for (String t : List.of("template", "template-classic", "template-ember", "template-meridian")) {
            try (InputStream in = getClass().getResourceAsStream("/templates/brand-book/" + t + ".html")) {
                String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(html).as(t).contains("<!-- NAME-PAGE -->", "<!-- /NAME-PAGE -->", "{{NAME_SYSTEM_HTML}}");
            }
        }
    }
}
