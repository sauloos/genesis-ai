package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.platform.print.PartnerStatus.State;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderStatusRollupTest {

    @Test
    void mapsPartnerStates() {
        assertEquals(PrintOrder.SENT_TO_PARTNER, OrderStatusRollup.lineStatus(State.RECEIVED));
        assertEquals(PrintOrder.SHIPPED, OrderStatusRollup.lineStatus(State.SHIPPED));
        assertEquals(PrintOrder.CANCELLED, OrderStatusRollup.lineStatus(State.CANCELLED));
        assertNull(OrderStatusRollup.lineStatus(State.FAILED));
    }

    @Test
    void orderIsTheLeastAdvancedLiveLine() {
        assertEquals(PrintOrder.IN_PRODUCTION,
            OrderStatusRollup.orderStatus(List.of(PrintOrder.SHIPPED, PrintOrder.IN_PRODUCTION)));
        assertEquals(PrintOrder.SHIPPED,
            OrderStatusRollup.orderStatus(List.of(PrintOrder.SHIPPED, PrintOrder.CANCELLED)));
        assertEquals(PrintOrder.CANCELLED,
            OrderStatusRollup.orderStatus(List.of(PrintOrder.CANCELLED, PrintOrder.CANCELLED)));
    }

    @Test
    void isAheadOnlyMovesForward() {
        assertTrue(OrderStatusRollup.isAhead(PrintOrder.SHIPPED, PrintOrder.IN_PRODUCTION));
        assertFalse(OrderStatusRollup.isAhead(PrintOrder.IN_PRODUCTION, PrintOrder.SHIPPED));
        assertFalse(OrderStatusRollup.isAhead(PrintOrder.SHIPPED, PrintOrder.SHIPPED));
    }
}
