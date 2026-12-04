package ai.genesisbrands.fulfilment.photos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrintAreaFinderTest {

    private final ObjectMapper json = new ObjectMapper();

    private JsonNode answer(String s) throws Exception {
        return json.readTree(s);
    }

    @Test
    void boxBecomesBoundsOnly() throws Exception {
        Map<String, Object> a = PrintAreaFinder.toArea(answer("""
            {"found":true,"shape":"box","corners":[[100,50],[300,50],[300,250],[100,250]],"bends":[[200,50],[300,150],[200,250],[100,150]]}"""),
            1, 1536, 1024);
        assertThat(a).containsEntry("x", 100L).containsEntry("y", 50L).containsEntry("w", 200L).containsEntry("h", 200L)
            .doesNotContainKeys("corners", "bends");
    }

    @Test
    void perspectiveScalesBackAndDropsBends() throws Exception {
        Map<String, Object> a = PrintAreaFinder.toArea(answer("""
            {"found":true,"shape":"perspective","corners":[[100,50],[300,60],[290,240],[110,250]],"bends":[[200,40],[300,150],[200,260],[100,150]]}"""),
            2, 3072, 2048);
        assertThat(a.get("corners")).isEqualTo(List.of(List.of(200L, 100L), List.of(600L, 120L), List.of(580L, 480L), List.of(220L, 500L)));
        assertThat(a).doesNotContainKey("bends").containsEntry("x", 200L).containsEntry("w", 400L);
    }

    @Test
    void curvedKeepsBendsAndBoundsFollowTheBulge() throws Exception {
        Map<String, Object> a = PrintAreaFinder.toArea(answer("""
            {"found":true,"shape":"curved","corners":[[100,100],[300,100],[300,200],[100,200]],"bends":[[200,80],[300,150],[200,220],[100,150]]}"""),
            1, 1536, 1024);
        assertThat(a).containsKey("bends");
        assertThat((long) a.get("y")).isLessThan(100L);
        assertThat((long) a.get("y") + (long) a.get("h")).isGreaterThan(200L);
    }

    @Test
    void pointsAreClampedIntoThePhoto() throws Exception {
        Map<String, Object> a = PrintAreaFinder.toArea(answer("""
            {"found":true,"shape":"perspective","corners":[[-20,10],[500,10],[500,300],[-5,300]],"bends":[[0,0],[0,0],[0,0],[0,0]]}"""),
            1, 400, 280);
        assertThat(a.get("corners")).isEqualTo(List.of(List.of(0L, 10L), List.of(400L, 10L), List.of(400L, 280L), List.of(0L, 280L)));
    }

    @Test
    void notFoundOrTooSmallIsRefused() {
        assertThatThrownBy(() -> PrintAreaFinder.toArea(answer("""
            {"found":false,"shape":"box","corners":[],"bends":[]}"""), 1, 100, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrintAreaFinder.toArea(answer("""
            {"found":true,"shape":"box","corners":[[1,1],[5,1],[5,5],[1,5]],"bends":[]}"""), 1, 100, 100)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PrintAreaFinder.toArea(answer("""
            {"found":true,"shape":"box","corners":[[1,1],[5,1]],"bends":[]}"""), 1, 100, 100)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shrinkKeepsSmallPhotosAndScalesLargeOnes() {
        assertThat(PrintAreaFinder.shrink(new BufferedImage(1152, 768, BufferedImage.TYPE_INT_RGB)).scale()).isEqualTo(1);
        PrintAreaFinder.Sent s = PrintAreaFinder.shrink(new BufferedImage(1536, 1024, BufferedImage.TYPE_INT_RGB));
        assertThat(s.image().getWidth()).isEqualTo(1152);
        assertThat(s.image().getHeight()).isEqualTo(768);
        assertThat(s.scale()).isCloseTo(1536.0 / 1152, org.assertj.core.data.Offset.offset(1e-9));
        PrintAreaFinder.Sent tall = PrintAreaFinder.shrink(new BufferedImage(1024, 1536, BufferedImage.TYPE_INT_RGB));
        assertThat(tall.image().getWidth()).isEqualTo(768);
    }

    @Test
    void promptNamesTheProductsSurface() {
        assertThat(PrintAreaFinder.prompt("CAP", null, 1536, 1024)).contains("the front panel").contains("1536x1024");
    }

    @Test
    void promptGivesThePartnersRealAreaAndMethod() throws Exception {
        var spec = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
            "{\"trim\":{\"w\":114,\"h\":44,\"unit\":\"mm\"},\"decoration\":\"embroidery\","
                + "\"printAreas\":[{\"key\":\"front\",\"x\":0,\"y\":0,\"w\":114,\"h\":44}]}");
        PrintAreaFinder.RealArea real = PrintAreaFinder.RealArea.of(spec);
        assertThat(real).isEqualTo(new PrintAreaFinder.RealArea(114, 44, "mm", true));
        assertThat(PrintAreaFinder.prompt("CAP", null, 1536, 1024, real))
            .contains("embroiders an area of exactly 114 x 44 mm").contains("114:44");
        assertThat(PrintAreaFinder.RealArea.of(null)).isNull();
    }

    @Test
    void capsCentreTheAreaOnTheFrontSeamOthersKeepOffSeams() {
        String cap = PrintAreaFinder.prompt("CAP", null, 1536, 1024);
        assertThat(cap).contains("Centre the area on that seam").doesNotContain("keep clear of seams");
        assertThat(PrintAreaFinder.prompt("TOTE", null, 1536, 1024)).contains("keep clear of seams")
            .doesNotContain("centre seam");
    }

    @Test
    @SuppressWarnings("unchecked")
    void capAreaSitsOnTheFrontPanelsAndTiltsWithTheBrim() throws Exception {
        // A cap turned so its brim rises to the right: the area must rise with it, not stay level.
        Map<String, Object> a = PrintAreaFinder.capArea(answer("""
            {"found":true,"seamMid":[800,380],"brimLeft":[470,610],"brimMid":[812,612],"brimRight":[985,555]}"""),
            1, 1536, 1024, null);
        List<List<Number>> c = (List<List<Number>>) a.get("corners");
        double tlY = c.get(0).get(1).doubleValue(), trY = c.get(1).get(1).doubleValue();
        double brY = c.get(2).get(1).doubleValue(), blY = c.get(3).get(1).doubleValue();
        assertThat(trY).isLessThan(tlY);              // top edge rises to the right
        assertThat(brY).isLessThan(blY);              // and so does the bottom
        assertThat(blY).isLessThan(612);              // above the brim
        double cx = (c.get(0).get(0).doubleValue() + c.get(1).get(0).doubleValue()) / 2;
        assertThat(cx).isBetween(740.0, 860.0);       // centred on the seam
        assertThat(a).containsKey("bends");
    }

    @Test
    void capAreaNeedsAllFourPoints() {
        assertThatThrownBy(() -> PrintAreaFinder.capArea(answer("""
            {"found":true,"seamMid":[800,380],"brimLeft":[470,610]}"""), 1, 1536, 1024, null))
            .isInstanceOf(RuntimeException.class);
        assertThat(PrintAreaFinder.byLandmarks("CAP")).isTrue();
        assertThat(PrintAreaFinder.byLandmarks("MUG")).isFalse();
    }
}
