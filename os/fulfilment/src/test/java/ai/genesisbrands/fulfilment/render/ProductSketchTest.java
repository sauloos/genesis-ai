package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductSketchTest {

    private final ObjectMapper json = new ObjectMapper();

    static final List<String> KINDS = List.of("BUSINESS_CARD", "BUSINESS_CARD_PREMIUM", "LETTERHEAD", "COMPLIMENT_SLIP",
        "NOTEPAD", "APPOINTMENT_CARD", "ENVELOPE", "FLYER", "POSTER", "BROCHURE", "POSTCARD", "STICKER", "VOUCHER",
        "STANDUP_BANNER", "WINDOW_DECAL", "A_FRAME", "VINYL_BANNER", "DESK_SIGN", "TABLECLOTH", "LANYARD", "NAME_BADGE",
        "TSHIRT", "HOODIE", "CAP", "TOTE", "APRON", "MUG", "BOTTLE", "TUMBLER", "CUP_SLEEVE", "SHOPPING_BAG", "LABEL",
        "TISSUE", "MAILER_BOX", "BRAND_BOOK_PRINTED", "ART_PRINT", "CANVAS", "PEN", "KEYCHAIN", "SOMETHING_NEW");

    /** Trim sizes from the seeded catalogue, for the contact sheet. */
    static final java.util.Map<String, int[]> TRIMS = java.util.Map.ofEntries(
        java.util.Map.entry("LETTERHEAD", new int[]{210, 297}), java.util.Map.entry("COMPLIMENT_SLIP", new int[]{210, 99}),
        java.util.Map.entry("NOTEPAD", new int[]{148, 210}), java.util.Map.entry("APPOINTMENT_CARD", new int[]{90, 50}),
        java.util.Map.entry("ENVELOPE", new int[]{220, 110}), java.util.Map.entry("FLYER", new int[]{148, 210}),
        java.util.Map.entry("POSTER", new int[]{297, 420}), java.util.Map.entry("POSTCARD", new int[]{148, 105}),
        java.util.Map.entry("VOUCHER", new int[]{210, 99}), java.util.Map.entry("STANDUP_BANNER", new int[]{850, 2000}),
        java.util.Map.entry("WINDOW_DECAL", new int[]{600, 400}), java.util.Map.entry("A_FRAME", new int[]{594, 841}),
        java.util.Map.entry("VINYL_BANNER", new int[]{2000, 1000}), java.util.Map.entry("DESK_SIGN", new int[]{300, 150}),
        java.util.Map.entry("NAME_BADGE", new int[]{90, 60}), java.util.Map.entry("LABEL", new int[]{100, 60}),
        java.util.Map.entry("ART_PRINT", new int[]{297, 420}), java.util.Map.entry("CANVAS", new int[]{500, 400}));

    @Test
    void everyKindDrawsWellFormedSvg() throws Exception {
        StringBuilder sheet = new StringBuilder("<html><style>figure svg{width:100%;height:auto}</style>"
            + "<body style=\"display:flex;flex-wrap:wrap;gap:8px;background:#eee\">");
        for (String kind : KINDS) {
            int[] t = TRIMS.getOrDefault(kind, new int[]{85, 55});
            String svg = ProductSketch.svg(kind, "{\"trim\":{\"w\":" + t[0] + ",\"h\":" + t[1] + "},\"areas\":[{},{}]}",
                "{\"colours\":[{\"label\":\"Navy\"}],\"stocks\":[{\"label\":\"Kraft\"}]}", json);
            DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(svg.getBytes(StandardCharsets.UTF_8)));
            assertFalse(svg.contains("<script"), kind);
            assertFalse(svg.contains("<text"), kind);
            sheet.append("<figure style=\"margin:0;width:200px;background:#f5f5f4\">").append(svg)
                .append("<figcaption>").append(kind).append("</figcaption></figure>");
        }
        // A contact sheet for eyeballing the drawings: build/product-sketches.html
        if (Files.isDirectory(Path.of("build"))) {
            Files.writeString(Path.of("build/product-sketches.html"), sheet.append("</body></html>"));
        }
    }

    @Test
    void readsProportionsColourAndStockButNeverWritesTemplateText() {
        ProductSketch.Spec s = ProductSketch.spec("tshirt", "{\"trim\":{\"w\":300,\"h\":400},\"areas\":[{}]}",
            "{\"colours\":[{\"label\":\"Black <script>\"}],\"stocks\":[{\"label\":\"Organic\"},{\"label\":\"Kraft\"}]}", json);
        assertEquals("TSHIRT", s.kind());
        assertEquals(0.75, s.ratio(), 0.001);
        assertFalse(s.twoSided());
        assertEquals("#2A2C30", s.colour());
        assertEquals("#C8A27A", s.stock());
        assertFalse(ProductSketch.draw(s).contains("script"));

        ProductSketch.Spec framed = ProductSketch.spec("ART_PRINT", null, "{\"colours\":[{\"label\":\"Oak frame\"}]}", json);
        assertEquals("#B98D5E", framed.frame());
        assertEquals(null, framed.colour());
    }

    @Test
    void marksStayReadableOnDarkAndLightSurfaces() {
        assertTrue(ProductSketch.ink("#2A2C30").startsWith("#FFFFFF"));
        assertTrue(ProductSketch.ink("#FFFFFF").startsWith("#000000"));
        double[] r = ProductSketch.fit(900.0 / 20, 240, 210);
        assertTrue(r[1] >= 24);
    }
}
