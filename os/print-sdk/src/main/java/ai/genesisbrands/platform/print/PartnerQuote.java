package ai.genesisbrands.platform.print;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * A partner's <em>cost</em> for an order (admin-only; never part of a client DTO). All amounts
 * are in {@link #currency()}.
 *
 * @param partnerId    the partner that quoted
 * @param currency     ISO 4217 currency code
 * @param lines        cost per line, in the order's line order
 * @param shippingCost shipping cost for the whole order
 * @param totalCost    production plus shipping (partner-side tax included where the partner charges it)
 * @param minDays      fastest expected delivery in days (production plus transit), or null when unknown
 * @param maxDays      slowest expected delivery in days, or null when unknown
 * @param expiresAt    when the partner stops honouring this quote, or null when it does not say
 */
public record PartnerQuote(
    String partnerId,
    String currency,
    List<LineCost> lines,
    BigDecimal shippingCost,
    BigDecimal totalCost,
    Integer minDays,
    Integer maxDays,
    Instant expiresAt
) {
    public PartnerQuote {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /**
     * @param lineId    the {@link PartnerOrderLine#lineId()} this cost is for
     * @param unitCost  cost of one item
     * @param lineCost  cost of the whole line (unit cost times quantity, after partner volume breaks)
     */
    public record LineCost(String lineId, BigDecimal unitCost, BigDecimal lineCost) {}
}
