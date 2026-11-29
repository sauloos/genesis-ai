package ai.genesisbrands.fulfilment.pricing;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * The pricing arithmetic, pure and free of Spring so it can be tested on its own.
 * <p>
 * Rules, in order, for one line of {@code qty} units:
 * <ol>
 *   <li>{@code list = unitCost × (1 + markup%)}: the category markup.</li>
 *   <li>The volume-tier discount and then the subscription-tier discount are applied to the
 *       <em>product</em> only: {@code product = list × (1 - volume%) × (1 - tier%) × qty}. Rush,
 *       when chosen, adds its percentage to the product: {@code × (1 + rush%)}.</li>
 *   <li>The margin floor: the line plus handling must clear cost by the minimum margin,
 *       {@code product ≥ unitCost × qty + max(minMargin, minMarginPercent × cost) - handling}.
 *       The floor beats any discount.</li>
 *   <li>Clean price: the line total is rounded <em>up</em> to the next {@code .00} or
 *       {@code .50} (never down, so the floor holds). The unit price shown is
 *       {@code lineTotal / qty} to four places.</li>
 *   <li>Shipping is passed through at the partner's cost, rounded up to {@code .00}/{@code .50},
 *       and the handling fee is added to it: the client sees one "shipping and handling" figure.</li>
 * </ol>
 */
public final class PricingMath {

    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PricingMath() {}

    /**
     * Inputs for one line. Every percentage is in percent (10 = 10%); null means none.
     *
     * @param unitCost         cost of one unit, in the quote currency
     * @param quantity         units, at least 1
     * @param shippingCost     shipping cost for the order, in the quote currency
     * @param markupPercent    category markup
     * @param volumePercent    volume-tier discount for this quantity
     * @param tierPercent      subscription-tier discount
     * @param rushPercent      rush surcharge, or null when not rushed
     * @param handling         handling fee for the order
     * @param minMargin        minimum gross margin (amount) for the order
     * @param minMarginPercent minimum gross margin as a percentage of cost
     */
    public record Input(BigDecimal unitCost, int quantity, BigDecimal shippingCost, BigDecimal markupPercent,
                        BigDecimal volumePercent, BigDecimal tierPercent, BigDecimal rushPercent,
                        BigDecimal handling, BigDecimal minMargin, BigDecimal minMarginPercent) {}

    /**
     * The result.
     *
     * @param lineTotal           the clean line total
     * @param unitPrice           {@code lineTotal / quantity}
     * @param shippingAndHandling clean shipping plus handling
     * @param floorApplied        true when the margin floor raised the price
     */
    public record Result(BigDecimal lineTotal, BigDecimal unitPrice, BigDecimal shippingAndHandling,
                         boolean floorApplied) {}

    /** Computes one line. */
    public static Result price(Input in) {
        if (in.quantity() < 1) throw new IllegalArgumentException("Quantity must be at least 1");
        BigDecimal qty = BigDecimal.valueOf(in.quantity());
        BigDecimal cost = nz(in.unitCost()).multiply(qty);
        BigDecimal handling = nz(in.handling());

        BigDecimal list = nz(in.unitCost()).multiply(BigDecimal.ONE.add(pct(in.markupPercent())));
        BigDecimal product = list.multiply(BigDecimal.ONE.subtract(pct(in.volumePercent())))
            .multiply(BigDecimal.ONE.subtract(pct(in.tierPercent())))
            .multiply(qty);
        if (in.rushPercent() != null) product = product.multiply(BigDecimal.ONE.add(pct(in.rushPercent())));

        BigDecimal margin = nz(in.minMargin()).max(cost.multiply(pct(in.minMarginPercent())));
        BigDecimal floor = cost.add(margin).subtract(handling);
        boolean floorApplied = product.compareTo(floor) < 0;
        if (floorApplied) product = floor;

        BigDecimal lineTotal = cleanUp(product.max(BigDecimal.ZERO));
        BigDecimal unit = lineTotal.divide(qty, 4, RoundingMode.HALF_UP);
        BigDecimal shipping = cleanUp(nz(in.shippingCost())).add(handling);
        return new Result(lineTotal, unit, shipping.setScale(2, RoundingMode.HALF_UP), floorApplied);
    }

    /** Rounds up to the next {@code .00} or {@code .50}. */
    public static BigDecimal cleanUp(BigDecimal amount) {
        return amount.divide(HALF, 0, RoundingMode.CEILING).multiply(HALF).setScale(2, RoundingMode.UNNECESSARY);
    }

    private static BigDecimal pct(BigDecimal percent) {
        return percent == null ? BigDecimal.ZERO : percent.divide(HUNDRED, MathContext.DECIMAL64);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }
}
