package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.fulfilment.render.MockupCompositor;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** A closed notebook's photo shows the front panel of its wrap-round cover, not the whole wrap. */
class DesignImagesPanelTest {

    private static final String NOTEBOOK = "{\"trim\":{\"w\":309.2,\"h\":216,\"unit\":\"mm\"},\"printAreas\":[{\"key\":\"cover\","
        + "\"x\":0,\"y\":0,\"w\":309.2,\"h\":216,\"panels\":[{\"key\":\"back\",\"x\":0,\"w\":151.1},"
        + "{\"key\":\"spine\",\"x\":151.1,\"w\":7},{\"key\":\"front\",\"x\":158.1,\"w\":151.1}]}]}";

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void findsTheFrontOrTheBackPanel() {
        PrintSpec spec = PrintSpec.parse(NOTEBOOK, json);
        double[] front = DesignImages.facePanel(spec, false);
        assertThat(front[0]).isCloseTo(158.1 / 309.2, within(1e-9));
        assertThat(front[1]).isCloseTo(151.1 / 309.2, within(1e-9));
        assertThat(DesignImages.facePanel(spec, true)[0]).isZero();
        assertThat(DesignImages.facePanel(PrintSpec.parse("{\"trim\":{\"w\":148,\"h\":210,\"unit\":\"mm\"}}", json), false)).isNull();
    }

    @Test
    void cropsThePreviewToThatPanel() {
        BufferedImage wrap = new BufferedImage(1000, 700, BufferedImage.TYPE_INT_RGB);
        for (int x = 512; x < 1000; x++) for (int y = 0; y < 700; y++) wrap.setRGB(x, y, 0xff0000);
        PrintSpec spec = PrintSpec.parse(NOTEBOOK, json);
        BufferedImage front = MockupCompositor.read(DesignImages.cropPanel(MockupCompositor.encode(wrap, "png"),
            DesignImages.facePanel(spec, false)));
        assertThat(front.getWidth()).isEqualTo(489);
        assertThat(front.getRGB(5, 350) & 0xffffff).isEqualTo(0xff0000);
    }
}
