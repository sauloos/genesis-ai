package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import static org.junit.jupiter.api.Assertions.*;

class CylinderTest {

    /** A 210 x 100 wrap: red left third, green middle, blue right third. */
    private static BufferedImage wrap() {
        BufferedImage img = new BufferedImage(2100, 1000, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 700, 1000);
        g.setColor(Color.GREEN);
        g.fillRect(700, 0, 700, 1000);
        g.setColor(Color.BLUE);
        g.fillRect(1400, 0, 700, 1000);
        g.dispose();
        return img;
    }

    @Test
    void theFrontShowsTheMiddleOfTheWrapAsWideAsTheMug() {
        Cylinder c = new Cylinder(210, 258);
        BufferedImage face = c.face(wrap(), 0);
        double diameter = 258 / Math.PI;
        assertEquals(diameter * Math.sin(Math.toRadians(Cylinder.SEEN)) * 10, face.getWidth(), 2);
        assertEquals(1000, face.getHeight());
        int mid = face.getRGB(face.getWidth() / 2, 500);
        assertEquals(0xff00ff00, mid, "the middle of the wrap faces the camera");
        // the edges turn away: the outer columns come from further round than a flat crop would reach
        assertEquals(0xffff0000, face.getRGB(2, 500));
        assertEquals(0xff0000ff, face.getRGB(face.getWidth() - 3, 500));
    }

    @Test
    void turningShowsTheEndsAndTheGapAtTheHandle() {
        Cylinder c = new Cylinder(210, 258);
        BufferedImage right = c.face(wrap(), 90);
        assertEquals(0xff0000ff, right.getRGB(right.getWidth() / 2, 500), "the right-hand end comes round");
        assertEquals(0, right.getRGB(right.getWidth() - 3, 500) >>> 24, "past the end of the wrap is the gap");
        BufferedImage left = c.face(wrap(), -90);
        assertEquals(0xffff0000, left.getRGB(left.getWidth() / 2, 500));
    }

    @Test
    void comesFromTheSpecsWrapArea() {
        ObjectMapper json = new ObjectMapper();
        PrintSpec mug = PrintSpec.parse("{\"trim\":{\"w\":209.6,\"h\":97.8},\"printAreas\":[{\"key\":\"wrap\",\"x\":0,\"y\":0,"
            + "\"w\":209.6,\"h\":97.8,\"circumference\":258}]}", json);
        assertEquals(new Cylinder(209.6, 258), Cylinder.of(mug));
        assertNull(Cylinder.of(PrintSpec.parse("{\"trim\":{\"w\":90,\"h\":50}}", json)));
        assertEquals(90, Cylinder.view(70));
        assertEquals(0, Cylinder.view(null));
        assertEquals(-90, Cylinder.view(-400));
    }
}
