package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrintSpecShapeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void aRoundProductKeepsItsContentInsideTheCircle() {
        PrintSpec round = PrintSpec.parse("{\"trim\":{\"w\":50.8,\"h\":50.8},\"bleed\":0,\"shape\":\"circle\"}", JSON);
        assertTrue(round.circle());
        // the square inside a 50.8 mm circle starts about 7.4 mm in
        assertEquals(50.8 * 0.15, round.safe(), 0.01);

        PrintSpec own = PrintSpec.parse("{\"trim\":{\"w\":50.8,\"h\":50.8},\"shape\":\"circle\",\"safe\":4}", JSON);
        assertEquals(4, own.safe(), 0.001);

        PrintSpec square = PrintSpec.parse("{\"trim\":{\"w\":50.8,\"h\":50.8},\"bleed\":0}", JSON);
        assertFalse(square.circle());
        assertNull(square.shape());
        assertEquals(3, square.safe(), 0.001);
    }
}
