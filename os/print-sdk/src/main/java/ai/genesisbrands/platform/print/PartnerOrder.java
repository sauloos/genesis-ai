package ai.genesisbrands.platform.print;

import java.util.List;

/**
 * An order as handed to a {@link PrintPartner}: what to make, where to ship it, under which
 * key. Contains no client identity beyond the ship-to address, and no tenant model.
 *
 * @param orderId        our own order id ({@code PrintOrder.id} in os/fulfilment), for the partner's reference field
 * @param idempotencyKey key that makes {@link PrintPartner#submit} safe to retry; null when only quoting
 * @param lines          the items, at least one
 * @param shipTo         the destination
 * @param currency       ISO 4217 currency the quote should be in, e.g. {@code GBP}, {@code USD}
 * @param shippingMethod partner-neutral method key ({@code standard}, {@code express}), or null for the default
 */
public record PartnerOrder(
    String orderId,
    String idempotencyKey,
    List<PartnerOrderLine> lines,
    ShipTo shipTo,
    String currency,
    String shippingMethod
) {
    public PartnerOrder {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }
}
