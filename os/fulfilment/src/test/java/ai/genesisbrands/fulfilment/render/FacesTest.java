package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class FacesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static final String TRIFOLD = """
        {"trim":{"w":297,"h":210,"unit":"mm"},"printAreas":[
          {"key":"outside","x":0,"y":0,"w":297,"h":210,"label":"Outside","panels":[
            {"key":"flap","label":"Inside flap","x":0,"w":97},{"key":"back","x":97,"w":100},{"key":"cover","label":"Cover","x":197,"w":100}]},
          {"key":"inside","x":0,"y":0,"w":297,"h":210,"panels":[
            {"key":"left","x":0,"w":100},{"key":"middle","x":100,"w":100},{"key":"right","x":200,"w":97}]}]}""";

    @Test
    void trimSizedAreasAreFacesWithTheirPanels() {
        PrintSpec s = PrintSpec.parse(TRIFOLD, mapper);
        List<PrintSpec.Face> faces = s.faces();
        assertThat(faces).extracting(PrintSpec.Face::key).containsExactly("outside", "inside");
        assertThat(faces.get(0).label()).isEqualTo("Outside");
        assertThat(faces.get(1).label()).isNotBlank();
        assertThat(faces.get(0).folded()).isTrue();
        assertThat(faces.get(0).panels()).extracting(PrintSpec.Panel::key).containsExactly("flap", "back", "cover");
        assertThat(faces.get(0).panels().get(2).x()).isEqualTo(197.0, within(1e-9));
    }

    @Test
    void businessCardHasTwoPlainFacesAndAMugOneWrap() {
        PrintSpec card = PrintSpec.parse("""
            {"trim":{"w":85,"h":55,"unit":"mm"},"printAreas":[{"key":"front","x":0,"y":0,"w":85,"h":55},{"key":"back","x":0,"y":0,"w":85,"h":55}]}""", mapper);
        assertThat(card.faces()).extracting(PrintSpec.Face::key).containsExactly("front", "back");
        assertThat(card.faces()).noneMatch(PrintSpec.Face::folded);

        PrintSpec mug = PrintSpec.parse("""
            {"trim":{"w":229,"h":95,"unit":"mm"},"printAreas":[{"key":"wrap","x":0,"y":0,"w":229,"h":95,"circumference":258}]}""", mapper);
        assertThat(mug.faces()).hasSize(1);
        assertThat(mug.printAreas().get(0).circumference()).isEqualTo(258.0, within(1e-9));
    }

    @Test
    void areasThatAreNotFacesAreLeftOut() {
        PrintSpec book = PrintSpec.parse("""
            {"trim":{"w":210,"h":280,"unit":"mm"},"printAreas":[{"key":"cover","x":0,"y":0,"w":210,"h":280},{"key":"pages","x":0,"y":0,"w":210,"h":280,"face":false},{"key":"pocket","x":10,"y":10,"w":50,"h":50}]}""", mapper);
        assertThat(book.faces()).extracting(PrintSpec.Face::key).containsExactly("cover");
        PrintSpec none = PrintSpec.parse("{\"trim\":{\"w\":85,\"h\":55,\"unit\":\"mm\"}}", mapper);
        assertThat(none.faces()).extracting(PrintSpec.Face::key).containsExactly("front");
    }

    @Test
    void faceContentIsCleanedPerFaceAndPanel() {
        Map<String, Object> raw = Map.of(
            "headline", "Hello",
            "panels", Map.of("cover", Map.of("headline", "Cover", "background", "primary"), "junk", "x"),
            "faces", Map.of("inside", Map.of("body", "Inside copy", "panels", Map.of("left", Map.of("subhead", "L")))));
        Map<String, Object> clean = FaceContent.clean(raw);
        List<PrintSpec.Face> faces = PrintSpec.parse(TRIFOLD, mapper).faces();

        Map<String, Object> outside = FaceContent.face(clean, faces, "outside");
        assertThat(outside).containsEntry("headline", "Hello").doesNotContainKey("faces");
        assertThat(FaceContent.panels(outside)).containsOnlyKeys("cover");
        assertThat(FaceContent.panels(outside).get("cover")).containsEntry("headline", "Cover");

        Map<String, Object> inside = FaceContent.face(clean, faces, "inside");
        assertThat(inside).containsEntry("body", "Inside copy");
        assertThat(FaceContent.panels(inside).get("left")).containsEntry("subhead", "L");
        assertThat(FaceContent.face(clean, faces, "missing")).isNull();
    }

    @Test
    void panelsTakeTheSidesLookUnlessTheySetTheirOwn() {
        Map<String, Object> side = FaceContent.clean(Map.of("background", "paper", "motif", "dots", "panels", Map.of(
            "flap", Map.of("headline", "Why us"),
            "cover", Map.of("headline", "Cover", "background", "primary"))));
        assertThat(FaceContent.panel(side, "flap")).containsEntry("background", "paper").containsEntry("motif", "dots");
        assertThat(FaceContent.panel(side, "cover")).containsEntry("background", "primary").containsEntry("headline", "Cover");
        assertThat(FaceContent.panel(side, "back")).containsEntry("variant", LayoutComposer.BLANK).containsEntry("background", "paper");
    }

    @Test
    void blankPanelKeepsTheFaceBackground() {
        assertThat(FaceContent.blankPanel(Map.of("background", "secondary")))
            .containsEntry("variant", LayoutComposer.BLANK).containsEntry("background", "secondary");
        assertThat(FaceContent.blankPanel(null)).containsEntry("background", "paper");
    }

    @Test
    void panelSpecIsThePanelWidthWithTheSameBleed() {
        PrintSpec s = PrintSpec.parse(TRIFOLD, mapper);
        PrintSpec p = DefaultLayoutRenderer.panelSpec(s, s.faces().get(0).panels().get(0));
        assertThat(p.trimW()).isEqualTo(97.0, within(1e-9));
        assertThat(p.trimH()).isEqualTo(210.0, within(1e-9));
        assertThat(p.bleed()).isEqualTo(s.bleed(), within(1e-9));
        assertThat(p.printAreas()).isEmpty();
    }

    @Test
    void imageStripJoinsLeftToRight() throws Exception {
        byte[] out = ImageStrip.join(List.of(png(30, 20), png(50, 40)));
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(out));
        assertThat(img.getWidth()).isEqualTo(80);
        assertThat(img.getHeight()).isEqualTo(40);
    }

    @Test
    void stitchPutsPanelsSideBySideOnOneFacePage() throws Exception {
        PrintSpec s = PrintSpec.parse(TRIFOLD, mapper);
        PageGeometry face = PageGeometry.of(s, false);
        List<PrintSpec.Panel> panels = s.faces().get(0).panels();
        List<byte[]> pdfs = new java.util.ArrayList<>();
        List<PageGeometry> geos = new java.util.ArrayList<>();
        List<Double> offsets = new java.util.ArrayList<>();
        for (PrintSpec.Panel p : panels) {
            PageGeometry g = PageGeometry.of(DefaultLayoutRenderer.panelSpec(s, p), false);
            geos.add(g);
            pdfs.add(pdf(g.page().w(), g.page().h()));
            offsets.add(p.x());
        }
        byte[] stitched = PrintPdfFinisher.stitch(pdfs, geos, offsets, face, s, "Tri-fold");
        try (PDDocument d = PDDocument.load(stitched)) {
            assertThat(d.getNumberOfPages()).isEqualTo(1);
            PDRectangle box = d.getPage(0).getMediaBox();
            assertThat(box.getWidth()).isEqualTo((float) (face.page().w() * 72 / 25.4), within(0.5f));
            assertThat(box.getHeight()).isEqualTo((float) (face.page().h() * 72 / 25.4), within(0.5f));
        }

        byte[] merged = PrintPdfFinisher.merge(List.of(stitched, stitched), face, s, "Tri-fold");
        try (PDDocument d = PDDocument.load(merged)) {
            assertThat(d.getNumberOfPages()).isEqualTo(2);
        }
    }

    private static byte[] png(int w, int h) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", o);
        return o.toByteArray();
    }

    private static byte[] pdf(double wMm, double hMm) throws Exception {
        try (PDDocument d = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle((float) (wMm * 72 / 25.4), (float) (hMm * 72 / 25.4)));
            d.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(d, page)) {
                cs.addRect(0, 0, page.getMediaBox().getWidth(), page.getMediaBox().getHeight());
                cs.fill();
            }
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            d.save(o);
            return o.toByteArray();
        }
    }
}
