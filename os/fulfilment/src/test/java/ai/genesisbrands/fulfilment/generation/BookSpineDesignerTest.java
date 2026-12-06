package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.service.ClientBrand;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookSpineDesignerTest {

    private final BookSpineDesigner designer =
        new BookSpineDesigner(null, null, null, null, null, null, new ObjectMapper());

    private static ClientBrand brand() {
        return new ClientBrand("One Way Coffee", "Roasted with intent",
            List.of(new ClientBrand.Swatch("#a33000", "primary"), new ClientBrand.Swatch("#f2d7c9", "secondary")),
            "Archivo", "IBM Plex Mono", null, null, "v1",
            List.of(new ClientBrand.LogoVersion("symbol", Map.of("full", "/api/assets/a.png", "reversed", "/api/assets/b.png"), true, null),
                new ClientBrand.LogoVersion("wordmark", Map.of("full", "/api/assets/c.png"))));
    }

    private static BookSpineDesigner.Covers covers(String frontEdge) {
        return new BookSpineDesigner.Covers(null, null, frontEdge, null);
    }

    @Test
    void theAgentsChoicesAreHeldToTheBrand() {
        ClientBrand b = brand();
        Map<String, Object> reply = new HashMap<>();
        reply.put("background", "#8C2F1B");
        reply.put("ink", "#ffffff");
        reply.put("accent", "not a colour");
        reply.put("titleFont", "body");
        reply.put("upper", "true");
        reply.put("tracking", "0.9");
        reply.put("logoVersion", "SYMBOL");
        reply.put("colourway", "Reversed");
        reply.put("foot", "Brand book · 2026 · a much longer line that runs on and on");
        reply.put("rules", true);
        reply.put("title", "Something else entirely");

        Map<String, Object> out = designer.check(reply, b, BrandTokens.from(b), covers("#a33000"));

        assertEquals("#8c2f1b", out.get("background"));
        assertEquals("#ffffff", out.get("accent"), "a bad accent falls back to the ink");
        assertEquals(BrandTokens.displayName("One Way Coffee"), out.get("title"), "the title is always the brand's name");
        assertEquals("IBM Plex Mono", out.get("titleFamily"));
        assertEquals(true, out.get("upper"));
        assertEquals(0.3, out.get("tracking"));
        assertEquals("symbol", out.get("logoVersion"));
        assertEquals("reversed", out.get("colourway"));
        assertTrue(((String) out.get("foot")).length() <= 40);
        assertEquals("IBM Plex Mono", out.get("footFamily"));
        assertEquals(true, out.get("rules"));
    }

    @Test
    void anUnknownLogoOrNoFootLeavesThemOutAndABadColourFallsBackToTheCoverEdge() {
        ClientBrand b = brand();
        Map<String, Object> reply = new HashMap<>();
        reply.put("background", "red-ish");
        reply.put("logoVersion", "monogram");
        reply.put("foot", "none");
        reply.put("tracking", "wide");

        Map<String, Object> out = designer.check(reply, b, BrandTokens.from(b), covers("#123456"));

        assertEquals("#123456", out.get("background"));
        assertEquals("Archivo", out.get("titleFamily"));
        assertFalse(out.containsKey("logoVersion"));
        assertFalse(out.containsKey("foot"));
        assertEquals(0.08, out.get("tracking"));
        assertEquals(false, out.get("rules"));
    }

    @Test
    void theEdgeColourIsTheMedianOfTheSpineSideColumn() {
        BufferedImage img = new BufferedImage(120, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0xa3, 0x30, 0x00));
        g.fillRect(0, 0, 120, 100);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 120, 10); // a light band at the head does not move the median
        g.setColor(Color.BLUE);
        g.fillRect(60, 0, 60, 100); // the far side is ignored
        g.dispose();
        assertEquals("#a33000", BookSpineDesigner.edge(img, true));
        assertEquals("#0000ff", BookSpineDesigner.edge(img, false));
    }

    @Test
    void theSourceHashChangesWithTheFile() {
        String a = BookSpineDesigner.hash("one".getBytes(StandardCharsets.UTF_8));
        assertEquals(64, a.length());
        assertEquals(a, BookSpineDesigner.hash("one".getBytes(StandardCharsets.UTF_8)));
        assertNotEquals(a, BookSpineDesigner.hash("two".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void aStoredDesignWithoutAMarkReadsBack() {
        var asset = new ai.genesisbrands.fulfilment.ClientAsset();
        var d = designer.toDesign(asset, """
            {"background":"#8c2f1b","ink":"#ffffff","accent":"#f2d7c9","title":"One Way Coffee",
             "titleFamily":"Archivo","upper":true,"tracking":0.08,"foot":"Brand book","footFamily":"IBM Plex Mono","rules":true}
            """).orElseThrow();
        assertEquals("#8c2f1b", d.background());
        assertEquals("One Way Coffee", d.title());
        assertTrue(d.upper());
        assertEquals(0.08, d.tracking());
        assertNull(d.mark());
        assertTrue(d.rules());
    }
}
