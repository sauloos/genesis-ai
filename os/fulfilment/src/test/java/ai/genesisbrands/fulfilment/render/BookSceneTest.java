package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.platform.print.CoverDimensions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookSceneTest {

    private static final CoverDimensions DIMS = new CoverDimensions(478, 326, 6, 17, 8, 20);

    private static BufferedImage flat(int w, int h, int rgb) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(rgb));
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }

    /** A uv plate whose every pixel sees one point of the cover, fully covered. */
    private static BufferedImage uvAt(int w, int h, double u, double v) {
        return flat(w, h, (int) Math.round(u * 255) << 16 | (int) Math.round(v * 255) << 8 | 0xff);
    }

    /** A cover sheet at 1 px per mm: back panel blue, spine red, front panel green. */
    private static CoverSheet sheet(CoverDimensions d) {
        BufferedImage img = flat((int) d.widthMm(), (int) d.heightMm(), 0x0000ff);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect((int) d.spineXMm(), 0, (int) d.spineMm(), (int) d.heightMm());
        g.setColor(Color.GREEN);
        g.fillRect((int) (d.spineXMm() + d.spineMm()), 0, (int) d.widthMm(), (int) d.heightMm());
        g.dispose();
        return new CoverSheet(img, 1, d);
    }

    @Test
    void aWhiteCoverGivesTheWhitePlateAndAColourIsLitByIt() {
        BufferedImage white = flat(4, 4, 0x808080), dark = flat(4, 4, 0x101010);
        // u at 0.9 of the file is on the front panel (green)
        BufferedImage out = new BookScene(white, dark, uvAt(4, 4, 0.9, 0.5), DIMS, 1).composite(sheet(DIMS));
        int rgb = out.getRGB(1, 1);
        assertEquals(0x10, (rgb >> 16) & 0xff, "no red in the cover: only the dark plate's gloss");
        assertEquals(0x80, (rgb >> 8) & 0xff, "full green: the white plate's light");
        assertEquals(0x10, rgb & 0xff);
    }

    @Test
    void whereNoCoverIsSeenTheRoomIsAsRendered() {
        BufferedImage white = flat(2, 2, 0xc0c0c0);
        BufferedImage out = new BookScene(white, white, flat(2, 2, 0), DIMS, 1).composite(sheet(DIMS));
        assertEquals(0xc0c0c0, out.getRGB(0, 0) & 0xffffff);
    }

    @Test
    void aThickerSpineKeepsEachPanelToItsOwnPart() {
        CoverDimensions client = new CoverDimensions(488, 326, 16, 17, 8, 20);
        // the scene's spine start, end and the file's edges land on the client's
        assertEquals(client.spineXMm(), BookScene.mapX(DIMS.spineXMm(), DIMS, client), 1e-9);
        assertEquals(client.spineXMm() + 16, BookScene.mapX(DIMS.spineXMm() + 6, DIMS, client), 1e-9);
        assertEquals(client.widthMm(), BookScene.mapX(DIMS.widthMm(), DIMS, client), 1e-9);
        assertEquals(0, BookScene.mapX(0, DIMS, client), 1e-9);
        // the middle of the scene's spine is the middle of the client's
        assertEquals(client.spineXMm() + 8, BookScene.mapX(DIMS.spineXMm() + 3, DIMS, client), 1e-9);
    }

    @Test
    void theSpineShowsTheSpinesColour() {
        BufferedImage white = flat(2, 2, 0xffffff), dark = flat(2, 2, 0);
        double u = (DIMS.spineXMm() + 3) / DIMS.widthMm();
        BufferedImage out = new BookScene(white, dark, uvAt(2, 2, u, 0.5), DIMS, 1).composite(sheet(DIMS));
        int rgb = out.getRGB(0, 0);
        assertTrue(((rgb >> 16) & 0xff) > 200 && ((rgb >> 8) & 0xff) < 60, "red spine, was " + Integer.toHexString(rgb));
    }

    /**
     * A look at real plates: BOOK_SCENE=<dir with white.png, dark.png, uv.png>
     * BOOK_COVER=<cover png> BOOK_DIMS=w,h,spine,wrap,hinge,inset [BOOK_GAIN=1.4]; writes
     * out.png in the plates' folder.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "BOOK_SCENE", matches = ".+")
    void proof() throws Exception {
        File dir = new File(System.getenv("BOOK_SCENE"));
        String[] d = System.getenv("BOOK_DIMS").split(",");
        CoverDimensions dims = new CoverDimensions(Double.parseDouble(d[0]), Double.parseDouble(d[1]),
            Double.parseDouble(d[2]), Double.parseDouble(d[3]), Double.parseDouble(d[4]), Double.parseDouble(d[5]));
        BufferedImage cover = ImageIO.read(new File(System.getenv("BOOK_COVER")));
        CoverSheet sheet = new CoverSheet(cover, cover.getWidth() / dims.widthMm(), dims);
        BookScene scene = new BookScene(ImageIO.read(new File(dir, "white.png")), ImageIO.read(new File(dir, "dark.png")),
            ImageIO.read(new File(dir, "uv.png")), dims, Double.parseDouble(java.util.Objects.requireNonNullElse(System.getenv("BOOK_GAIN"), "1")));
        ImageIO.write(scene.composite(sheet), "png", new File(dir, "out.png"));
    }
}
