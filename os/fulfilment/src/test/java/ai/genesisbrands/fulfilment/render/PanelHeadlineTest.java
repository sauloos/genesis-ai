package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A panel of a folded cover (a notebook's back or spine) left without a headline shows none; a
 * whole side still falls back to the brand name.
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
}
