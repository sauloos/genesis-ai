package ai.genesisbrands.fulfilment.render;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogoToneTest {

    /** A transparent design with one filled block of {@code c}. */
    static byte[] design(Color c) throws Exception {
        BufferedImage img = new BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(20, 20, 160, 60);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @Test
    void aBlackDesignIsDarkAndOffersNoBrandColours() throws Exception {
        LogoTone.Ink ink = LogoTone.measure(design(Color.BLACK), "full");
        assertEquals(LogoTone.DARK, ink.mainTone());
        assertFalse(ink.brandOffered());
        assertEquals(List.of(LogoTone.DARK, LogoTone.LIGHT), ink.choices());
        assertEquals(LogoTone.LIGHT, LogoTone.auto(ink, "#111111"));
        assertEquals(LogoTone.DARK, LogoTone.auto(ink, "#ffffff"));
    }

    @Test
    void aColouredDesignKeepsItsColoursWhereTheyRead() throws Exception {
        LogoTone.Ink ink = LogoTone.measure(design(new Color(0xc6, 0x28, 0x28)), "full");
        assertEquals(LogoTone.BRAND, ink.mainTone());
        assertTrue(ink.brandOffered());
        assertEquals(LogoTone.BRAND, LogoTone.auto(ink, "#ffffff"));
        // Red on navy is hard to see, so Auto turns the logo light.
        assertTrue(LogoTone.contrast(ink, LogoTone.BRAND, "#1f2a44") < LogoTone.READABLE);
        assertEquals(LogoTone.LIGHT, LogoTone.auto(ink, "#1f2a44"));
    }

    @Test
    void theColourWayTheDirectorPlacedDecidesTheMainTone() throws Exception {
        assertEquals(LogoTone.LIGHT, LogoTone.measure(design(Color.WHITE), "reversed").mainTone());
        assertEquals(LogoTone.DARK, LogoTone.measure(design(Color.RED), "one").mainTone());
        assertEquals(LogoTone.LIGHT, LogoTone.measure(design(Color.WHITE), "full").mainTone());
    }

    @Test
    void aColoursOwnChangeBeatsTheAllColoursChoiceWhichBeatsAuto() throws Exception {
        LogoTone.Ink ink = LogoTone.measure(design(Color.BLACK), null);
        LogoTone.Setting s = LogoTone.Setting.of(Map.of("all", "light", "colours", Map.of("white", "dark")));
        assertEquals(LogoTone.DARK, LogoTone.resolve(s, ink, "white", "#ffffff"));
        assertEquals(LogoTone.LIGHT, LogoTone.resolve(s, ink, "sand", "#e8dcc4"));
        assertEquals(LogoTone.DARK, LogoTone.resolve(LogoTone.Setting.AUTO_ALL, ink, "sand", "#e8dcc4"));
        // Brand colours are not a choice for a black design, so asking for them falls back to Auto.
        LogoTone.Setting brand = LogoTone.Setting.of(Map.of("all", "brand"));
        assertEquals(LogoTone.LIGHT, LogoTone.resolve(brand, ink, "black", "#111111"));
    }

    @Test
    void anUnreadableSettingIsAuto() {
        assertTrue(LogoTone.Setting.of("dark").isDefault());
        assertTrue(LogoTone.Setting.of(Map.of("all", "neon", "colours", Map.of("x", "pink"))).isDefault());
    }

    @Test
    void aRecolouredRasterLogoDropsItsWhiteBox() throws Exception {
        BufferedImage img = new BufferedImage(4, 1, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, 0xffffffff); // white box
        img.setRGB(1, 0, 0xff000000); // black mark
        img.setRGB(2, 0, 0xffc62828); // red mark
        img.setRGB(3, 0, 0x00000000); // clear
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        BufferedImage r = ImageIO.read(new ByteArrayInputStream(LogoTone.recolourRaster(out.toByteArray(), "#ffffff")));
        assertEquals(0, r.getRGB(0, 0) >>> 24);
        assertEquals(0xffffffff, r.getRGB(1, 0));
        assertEquals(255, r.getRGB(2, 0) >>> 24);
        assertEquals(0, r.getRGB(3, 0) >>> 24);
    }

    @Test
    void aRecolouredSvgTakesTheInkAndLosesItsWhites() {
        String svg = "<svg><rect fill=\"#FFFFFF\"/><path fill=\"#c62828\"/><circle style=\"fill:#123\"/></svg>";
        String out = LogoTone.recolourSvg(svg, "#ffffff");
        assertTrue(out.startsWith("<svg fill=\"#ffffff\""), out);
        assertTrue(out.contains("<rect fill=\"none\""), out);
        assertTrue(out.contains("<path fill=\"#ffffff\""), out);
        assertTrue(out.contains("fill:#ffffff"), out);
    }

    @Test
    void oneInkTokensAndPaperBackgrounds() {
        BrandTokens t = LogoTone.tokens(BrandTokens.sampleBrand(), LogoTone.LIGHT);
        assertEquals("#ffffff", t.primary());
        assertEquals("#141414", t.paper());
        Map<String, Object> c = LogoTone.content(Map.of("background", "primary",
            "faces", List.of(Map.of("background", "accent", "headline", "Hi"))));
        assertEquals("paper", c.get("background"));
        assertEquals("paper", ((Map<?, ?>) ((List<?>) c.get("faces")).get(0)).get("background"));
        assertEquals("Hi", ((Map<?, ?>) ((List<?>) c.get("faces")).get(0)).get("headline"));
    }
}
