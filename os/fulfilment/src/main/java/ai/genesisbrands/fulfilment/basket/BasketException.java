package ai.genesisbrands.fulfilment.basket;

import ai.genesisbrands.fulfilment.orders.OrderException;

import java.util.List;

/**
 * A refused basket operation that names the lines in the way (a proof to approve, a product that
 * cannot be printed). It is an {@link OrderException}, so any handler for those still answers with
 * its status and message; the basket's own handlers add the {@code blockers}.
 */
public class BasketException extends OrderException {

    private final List<BasketService.Blocker> blockers;

    public BasketException(int status, String message, List<BasketService.Blocker> blockers) {
        super(status, message);
        this.blockers = blockers == null ? List.of() : List.copyOf(blockers);
    }

    public List<BasketService.Blocker> blockers() {
        return blockers;
    }
}
