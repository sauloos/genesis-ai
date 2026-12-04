package ai.genesisbrands.agent.logo;

import ai.genesisbrands.fulfilment.render.HtmlPageRasterizer;
import ai.genesisbrands.fulfilment.render.PlaywrightPageRasterizer;
import ai.genesisbrands.service.BlobStorageService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogoFamilyRendererTest {

    /** A browser stand-in: a solid block the size of the viewport, on transparency. */
    static final class FakeRasterizer implements HtmlPageRasterizer {
        final List<String> pages = new java.util.ArrayList<>();

        @Override
        public byte[] png(String html, int w, int h, double scale, double[] clip, boolean transparent) {
            pages.add(html);
            BufferedImage img = new BufferedImage((int) (w * scale), (int) (h * scale), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setColor(new Color(0x2f5d50));
            g.fillRect(20, 20, img.getWidth() - 40, img.getHeight() - 40);
            g.dispose();
            return LogoFamilyRendererTest.png(img);
        }

        @Override
        public byte[] pdf(String html, double w, double h) {
            throw new UnsupportedOperationException();
        }
    }

    static final class MemoryBlobs extends BlobStorageService {
        final Map<String, byte[]> files = new HashMap<>();

        @Override public void upload(String path, byte[] data) { files.put(path, data); }
        @Override public byte[] download(String path) throws IOException {
            byte[] b = files.get(path);
            if (b == null) throw new IOException("missing " + path);
            return b;
        }
    }

    private static byte[] png(BufferedImage img) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BufferedImage read(byte[] png) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    /** Two discs on transparency, like an image model's symbol. */
    static byte[] symbol() {
        BufferedImage img = new BufferedImage(400, 400, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0xc8553d));
        g.fillOval(80, 80, 240, 240);
        g.setColor(new Color(0x2f5d50));
        g.fillOval(150, 150, 100, 100);
        g.dispose();
        return png(img);
    }

    private static LogoFamilyRenderer renderer(MemoryBlobs blobs, HtmlPageRasterizer r) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (r != null) beans.addBean("rasterizer", r);
        return new LogoFamilyRenderer(blobs, beans.getBeanProvider(HtmlPageRasterizer.class));
    }

    private static final LogoFamilyRenderer.Input INPUT =
        new LogoFamilyRenderer.Input("Harbour & Co", "Fraunces", "#2F5D50", "#C8553D", LogoFamily.HORIZONTAL);

    @Test
    void makesEveryVersionInEveryWayWithTheComposedPrimaryFirst() throws IOException {
        MemoryBlobs blobs = new MemoryBlobs();
        blobs.upload("logos/e/lockup.png", symbol());
        blobs.upload("logos/e/symbol.png", symbol());
        FakeRasterizer raster = new FakeRasterizer();
        LogoOutput logo = new LogoOutput("e", LogoOutput.Method.IDEOGRAM, null, null, null,
            "/api/assets/logos/e/lockup.png", null, null, 1, "/api/assets/logos/e/symbol.png", null, null, null);

        LogoFamily family = renderer(blobs, raster).render("e", "EVOLVED", "g1", logo, INPUT);

        assertEquals("horizontal", family.primary());
        assertEquals(List.of("horizontal", "lockup", "stacked", "symbol", "wordmark", "icon"),
            family.versions().stream().map(LogoFamily.Version::key).toList());
        assertEquals(List.of("full", "one", "reversed"), List.copyOf(family.version("stacked").files().keySet()));
        assertEquals(List.of("full", "favicon"), List.copyOf(family.version("icon").files().keySet()));
        assertEquals("/api/assets/assets/logos/e/evolved-g1-family/wordmark-reversed.png",
            family.version("wordmark").files().get("reversed"));
        assertEquals(3, raster.pages.size(), "horizontal, stacked and wordmark are composed");
        assertTrue(raster.pages.get(0).contains("Harbour &amp; Co"), "the name is escaped");
        assertTrue(raster.pages.get(0).contains("family=Fraunces"));

        BufferedImage icon = read(blobs.files.get("assets/logos/e/evolved-g1-family/icon-full.png"));
        assertEquals(512, icon.getWidth());
        assertEquals(new Color(0xc8553d).getRGB(), icon.getRGB(5, 256), "the icon ground is the icon colour");
        assertEquals(32, read(blobs.files.get("assets/logos/e/evolved-g1-family/icon-favicon.png")).getWidth());
    }

    @Test
    void aWordmarkLogoGetsNoComposedVersionsAndNoSymbol() throws IOException {
        MemoryBlobs blobs = new MemoryBlobs();
        blobs.upload("l.png", symbol());
        blobs.upload("s.png", symbol());
        FakeRasterizer raster = new FakeRasterizer();
        LogoOutput logo = new LogoOutput("e", LogoOutput.Method.IDEOGRAM, null, null, null,
            "/api/assets/l.png", null, null, 1, "/api/assets/s.png", null, null, null);
        var in = new LogoFamilyRenderer.Input("One Way", "Archivo", "#2F5D50", "#2F5D50", LogoFamily.LOCKUP, true);
        LogoFamily family = renderer(blobs, raster).render("e", "DISRUPTIVE", "g", logo, in);
        assertEquals("lockup", family.primary());
        assertEquals(List.of("lockup", "icon"), family.versions().stream().map(LogoFamily.Version::key).toList());
        assertTrue(raster.pages.isEmpty(), "nothing is composed beside a wordmark");
    }

    @Test
    void aFontWithAParentheticalStillLoadsFromGoogleFonts() {
        String html = LogoFamilyRenderer.wordmarkHtml("One Way", "Archivo (Black/Expanded)", "#111111").html();
        assertTrue(html.contains("family=Archivo:wght@400;600;700"), html);
        assertTrue(html.contains("family=Archivo&amp;display=block"), "a plain request loads it when the weights fail");
        assertTrue(html.contains("font-family:'Archivo',"));
    }

    @Test
    void aRegenerationKeepsTheApprovedImagePrimary() throws IOException {
        MemoryBlobs blobs = new MemoryBlobs();
        blobs.upload("l.png", symbol());
        blobs.upload("s.png", symbol());
        LogoOutput logo = new LogoOutput("e", LogoOutput.Method.CLIENT, null, null, null,
            "/api/assets/l.png", null, null, 1, "/api/assets/s.png", null, null, null);
        var in = new LogoFamilyRenderer.Input("Harbour", null, "#2F5D50", "#2F5D50", LogoFamily.LOCKUP);
        LogoFamily family = renderer(blobs, new FakeRasterizer()).render("e", "ANCHORED", "g", logo, in);
        assertEquals("lockup", family.primary());
        assertEquals("lockup", family.versions().get(0).key());
    }

    @Test
    void withoutABrowserOnlyTheImageVersionsAreMade() throws IOException {
        MemoryBlobs blobs = new MemoryBlobs();
        blobs.upload("s.png", symbol());
        LogoOutput logo = new LogoOutput("e", LogoOutput.Method.IDEOGRAM, null, null, null,
            null, null, null, 1, "/api/assets/s.png", null, null, null);
        LogoFamily family = renderer(blobs, null).render("e", "ANCHORED", "g", logo, INPUT);
        assertEquals("symbol", family.primary(), "a missing primary falls back to the first version made");
        assertEquals(List.of("symbol", "icon"), family.versions().stream().map(LogoFamily.Version::key).toList());
    }

    @Test
    void nothingToMakeIsNull() {
        LogoOutput logo = new LogoOutput("e", LogoOutput.Method.IDEOGRAM, null, null, null, null, null, null, 1);
        var noName = new LogoFamilyRenderer.Input(" ", null, "#2F5D50", null, LogoFamily.HORIZONTAL);
        assertNull(renderer(new MemoryBlobs(), new FakeRasterizer()).render("e", "ANCHORED", "g", logo, noName));
        var named = renderer(new MemoryBlobs(), new FakeRasterizer()).render("e", "ANCHORED", "g", logo, INPUT);
        assertEquals(List.of("wordmark"), named.versions().stream().map(LogoFamily.Version::key).toList(),
            "a name alone still makes a wordmark");
    }

    @Test
    void anOpaquePictureGetsOnlyItsFullColourWay() throws IOException {
        BufferedImage photo = new BufferedImage(300, 200, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = photo.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 300, 200);
        g.setColor(Color.RED);
        g.fillRect(100, 50, 100, 100);
        g.dispose();
        MemoryBlobs blobs = new MemoryBlobs();
        blobs.upload("own.png", png(photo));
        LogoOutput logo = new LogoOutput("e", LogoOutput.Method.CLIENT, null, null, null,
            "/api/assets/own.png", null, null, 1);
        var in = new LogoFamilyRenderer.Input("Harbour", null, "#2F5D50", null, LogoFamily.LOCKUP);
        LogoFamily family = renderer(blobs, null).render("e", "ANCHORED", "g", logo, in);
        assertEquals(List.of("full"), List.copyOf(family.version("lockup").files().keySet()));
    }

    @Test
    void recolourKeepsShapeAndPaintsEveryVisiblePixel() throws IOException {
        BufferedImage img = new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(2, 2, new Color(200, 80, 60, 255).getRGB());
        img.setRGB(3, 3, new Color(10, 200, 60, 128).getRGB());
        BufferedImage out = read(LogoFamilyRenderer.recolour(png(img), "#FFFFFF"));
        assertEquals(0xffffffff, out.getRGB(2, 2));
        assertEquals(128, (out.getRGB(3, 3) >>> 24) & 0xff, "alpha is kept");
        assertEquals(0, (out.getRGB(0, 0) >>> 24) & 0xff, "transparent stays transparent");
    }

    /** A real render to look at: {@code -DlogoFamily.dir=/some/dir} writes every file there. */
    @Test
    void writesARealFamilyWhenAsked() throws IOException {
        String dir = System.getProperty("logoFamily.dir", "");
        if (dir.isBlank()) return;
        Path out = Files.createDirectories(Path.of(dir));
        PlaywrightPageRasterizer browser = new PlaywrightPageRasterizer();
        try {
            var made = renderer(new MemoryBlobs(), browser).make(symbol(), symbol(), INPUT);
            for (var m : made) {
                for (var f : m.files().entrySet()) Files.write(out.resolve(m.key() + "-" + f.getKey() + ".png"), f.getValue());
            }
        } finally {
            browser.close();
        }
    }
}
