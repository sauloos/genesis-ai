package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.ClientAssetStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TwoUpSceneTest {

    private static BufferedImage solid(Color c, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(c);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }

    @Test
    void frontSitsOverBackAndBothShow() throws Exception {
        BufferedImage front = solid(new Color(0x1E3A8A), 1050, 600);
        BufferedImage back = solid(new Color(0xF59E0B), 1050, 600);
        BufferedImage out = TwoUpScene.render(front, back);
        assertEquals(TwoUpScene.W, out.getWidth());
        assertEquals(TwoUpScene.H, out.getHeight());
        // The front's centre is the front colour, the back's top-left area is the back colour.
        assertEquals(0x1E3A8A, out.getRGB((int) (TwoUpScene.W * 0.62), (int) (TwoUpScene.H * 0.60)) & 0xFFFFFF);
        assertEquals(0xF59E0B, out.getRGB((int) (TwoUpScene.W * 0.25), (int) (TwoUpScene.H * 0.30)) & 0xFFFFFF);
        String dir = System.getenv("TWO_UP_OUT");
        if (dir != null) Files.write(Path.of(dir, "two-up.jpg"), TwoUpScene.jpg(front, back));
    }

    @Test
    void fitsOnlyFlatTwoSidedDesignsWithTwoSideImages() {
        ObjectMapper m = new ObjectMapper();
        PrintSpec two = PrintSpec.parse("{\"trim\":{\"w\":88.9,\"h\":50.8,\"unit\":\"mm\"},"
            + "\"printAreas\":[{\"key\":\"front\",\"x\":0,\"y\":0,\"w\":88.9,\"h\":50.8},{\"key\":\"back\",\"x\":0,\"y\":0,\"w\":88.9,\"h\":50.8}]}", m);
        PrintSpec one = PrintSpec.parse("{\"trim\":{\"w\":88.9,\"h\":50.8,\"unit\":\"mm\"}}", m);
        List<ClientAssetStore.StoredFormat> sides = List.of(
            new ClientAssetStore.StoredFormat("png", "image/png", "k/png"),
            new ClientAssetStore.StoredFormat("face-front", "image/png", "k/front"),
            new ClientAssetStore.StoredFormat("face-back", "image/png", "k/back"));
        assertTrue(TwoUpScene.fits(two, sides));
        assertEquals(List.of("k/front", "k/back"), TwoUpScene.sideKeys(sides));
        assertFalse(TwoUpScene.fits(one, sides));
        assertFalse(TwoUpScene.fits(two, sides.subList(0, 2)));
        assertFalse(TwoUpScene.fits(null, sides));
    }
}
