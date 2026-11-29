package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class PageGeometryTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private PrintSpec spec(String json) {
        return PrintSpec.parse(json, mapper);
    }

    @Test
    void physicalDefaultsAreThreeMillimetreBleedAndSafeAtCmyk300() {
        PrintSpec s = spec("{\"trim\":{\"w\":85,\"h\":55,\"unit\":\"mm\"}}");
        assertThat(s.bleedMm()).isEqualTo(3.0, within(1e-9));
        assertThat(s.safeMm()).isEqualTo(3.0, within(1e-9));
        assertThat(s.dpi()).isEqualTo(300);
        assertThat(s.colourMode()).isEqualTo("CMYK");
        assertThat(s.cropMarks()).isTrue();
        assertThat(s.digital()).isFalse();
    }

    @Test
    void inchSpecsConvertToMillimetres() {
        PrintSpec s = spec("{\"trim\":{\"w\":3.5,\"h\":2,\"unit\":\"in\"},\"bleed\":0.125}");
        assertThat(s.trimWmm()).isEqualTo(88.9, within(1e-9));
        assertThat(s.trimHmm()).isEqualTo(50.8, within(1e-9));
        assertThat(s.bleedMm()).isEqualTo(3.175, within(1e-9));
        // default safe is 3mm expressed in the spec's own unit
        assertThat(s.safeMm()).isEqualTo(3.0, within(1e-9));
    }

    @Test
    void pixelSpecsAreDigitalWithNoBleedOrMarks() {
        PrintSpec s = spec("{\"trim\":{\"w\":1080,\"h\":1350,\"unit\":\"px\"},\"bleed\":20,\"cropMarks\":true}");
        assertThat(s.digital()).isTrue();
        assertThat(s.bleed()).isZero();
        assertThat(s.cropMarks()).isFalse();
        assertThat(s.colourMode()).isEqualTo("RGB");
        assertThat(s.safe()).isEqualTo(54); // 5% of the short side

        PageGeometry g = PageGeometry.of(s, true);
        assertThat(g.marks()).isFalse();
        assertThat(g.viewportW()).isEqualTo(1080);
        assertThat(g.viewportH()).isEqualTo(1350);
        assertThat(g.previewScale(g.trim(), 1600)).isEqualTo(1.0);
        assertThat(g.printScale(300)).isEqualTo(1.0);
    }

    @Test
    void pageGrowsByBleedAndMarksAroundTheTrim() {
        PageGeometry g = PageGeometry.of(spec("{\"trim\":{\"w\":100,\"h\":50,\"unit\":\"mm\"},\"bleed\":3,\"safe\":4}"), false);
        double m = 3 + PageGeometry.MARK_GAP + PageGeometry.MARK_LENGTH + PageGeometry.MARK_MARGIN;
        assertThat(g.margin()).isEqualTo(m);
        assertThat(g.pageW()).isEqualTo(100 + 2 * m);
        assertThat(g.pageH()).isEqualTo(50 + 2 * m);
        assertThat(g.trim()).isEqualTo(new PageGeometry.Rect(m, m, 100, 50));
        assertThat(g.bleedBox()).isEqualTo(new PageGeometry.Rect(m - 3, m - 3, 106, 56));
        assertThat(g.safeArea()).isEqualTo(new PageGeometry.Rect(m + 4, m + 4, 92, 42));
    }

    @Test
    void noMarksMeansThePageIsTheBleedBox() {
        PageGeometry g = PageGeometry.of(spec("{\"trim\":{\"w\":100,\"h\":50,\"unit\":\"mm\"},\"bleed\":2,\"cropMarks\":false}"), false);
        assertThat(g.marks()).isFalse();
        assertThat(g.page()).isEqualTo(g.bleedBox());
        assertThat(g.cropMarks()).isEmpty();
        // a proof still shows marks on a physical product
        assertThat(PageGeometry.of(spec("{\"trim\":{\"w\":100,\"h\":50,\"unit\":\"mm\"},\"bleed\":2,\"cropMarks\":false}"), true).marks()).isTrue();
    }

    @Test
    void cropMarksSitOutsideTheBleedAndOnTheTrimLines() {
        PageGeometry g = PageGeometry.of(spec("{\"trim\":{\"w\":100,\"h\":50,\"unit\":\"mm\"},\"bleed\":3}"), false);
        PageGeometry.Rect t = g.trim();
        PageGeometry.Rect b = g.bleedBox();
        assertThat(g.cropMarks()).hasSize(8).allSatisfy(l -> {
            boolean horizontal = l.y1() == l.y2();
            if (horizontal) {
                assertThat(l.y1()).isIn(t.y(), t.bottom());
                assertThat(Math.max(l.x1(), l.x2()) <= b.x() || Math.min(l.x1(), l.x2()) >= b.right()).isTrue();
                assertThat(Math.abs(l.x2() - l.x1())).isEqualTo(PageGeometry.MARK_LENGTH, within(1e-9));
            } else {
                assertThat(l.x1()).isIn(t.x(), t.right());
                assertThat(Math.max(l.y1(), l.y2()) <= b.y() || Math.min(l.y1(), l.y2()) >= b.bottom()).isTrue();
            }
            assertThat(Math.min(l.x1(), l.x2())).isGreaterThanOrEqualTo(0);
            assertThat(Math.max(l.x1(), l.x2())).isLessThanOrEqualTo(g.pageW());
        });
    }

    @Test
    void pdfBoxesAreInPointsWithYFlipped() {
        PageGeometry g = PageGeometry.of(spec("{\"trim\":{\"w\":25.4,\"h\":50.8,\"unit\":\"mm\"},\"bleed\":0,\"cropMarks\":false}"), false);
        float[] box = g.pdfBox(new PageGeometry.Rect(0, 0, 25.4, 25.4)); // top half of the page
        assertThat(box[0]).isEqualTo(0f, within(1e-3f));
        assertThat(box[1]).isEqualTo(72f, within(1e-3f)); // its lower edge is 1 inch above the bottom
        assertThat(box[2]).isEqualTo(72f, within(1e-3f));
        assertThat(box[3]).isEqualTo(72f, within(1e-3f));
    }

    @Test
    void scalesAndPixelSizes() {
        PageGeometry g = PageGeometry.of(spec("{\"trim\":{\"w\":4,\"h\":6,\"unit\":\"in\"},\"bleed\":0,\"cropMarks\":false}"), false);
        assertThat(PageGeometry.cssPx(25.4)).isEqualTo(96.0, within(1e-9));
        assertThat(g.printScale(300)).isEqualTo(300 / 96.0, within(1e-9));
        assertThat(PageGeometry.pixelSize(g.trim(), g.printScale(300))).containsExactly(1200, 1800);
        double preview = g.previewScale(g.trim(), 1600);
        assertThat(PageGeometry.pixelSize(g.trim(), preview)[1]).isEqualTo(1600);
        // a huge banner is clamped, never below the minimum scale
        PageGeometry huge = PageGeometry.of(spec("{\"trim\":{\"w\":20000,\"h\":20000,\"unit\":\"mm\"},\"bleed\":0,\"cropMarks\":false}"), false);
        assertThat(huge.previewScale(huge.trim(), 1600)).isEqualTo(0.05);
    }

    @Test
    void invalidSpecsAreRejected() {
        assertThatThrownBy(() -> spec("{}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> spec("{\"trim\":{\"w\":0,\"h\":10}}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> spec("not json")).isInstanceOf(IllegalArgumentException.class);
    }
}
