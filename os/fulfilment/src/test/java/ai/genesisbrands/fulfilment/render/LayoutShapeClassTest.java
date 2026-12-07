package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The safe area is the size container, so a container query cannot restyle it: its shape is a
 * class computed from the geometry, and the CSS keys off that class.
 */
class LayoutShapeClassTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private String splitPoster(double w, double h) {
        PrintSpec spec = PrintSpec.parse("{\"trim\":{\"w\":" + w + ",\"h\":" + h + ",\"unit\":\"mm\"},\"layout\":\"poster\"}", mapper);
        return LayoutComposer.compose(new LayoutComposer.Composition(spec, PageGeometry.of(spec, false), LayoutFamily.POSTER,
            BrandTokens.fromMap(Map.of()), LayoutContent.from(Map.of("variant", "split", "headline", "Hi")), false, false, "t"));
    }

    @Test
    void wideSafeAreasCarryTheirShapeAsAClass() {
        assertThat(splitPoster(2000, 600)).contains("class=\"safe poster landscape wide v-split\"");
        assertThat(splitPoster(210, 99)).contains("class=\"safe poster landscape wide v-split\"");
        assertThat(splitPoster(420, 297)).contains("class=\"safe poster landscape v-split\"");
        assertThat(splitPoster(297, 420)).contains("class=\"safe poster v-split\"");
        assertThat(splitPoster(850, 2000)).contains("class=\"safe poster tall v-split\"");
    }

    @Test
    void noRuleQueriesTheContainerItRestyles() {
        String html = splitPoster(2000, 600);
        assertThat(html).doesNotContain("@container").contains(".poster.landscape.v-split{flex-direction:row}");
    }
}
