package ai.genesisbrands.fulfilment.pricing;

import java.math.BigDecimal;

/**
 * Pluggable tax seam. {@link PricingServiceImpl} asks it for the tax on a quote. With no bean of
 * this type, tax is zero (Stripe Tax is deferred); a module or app supplies one bean to collect it.
 */
public interface TaxCalculator {

    /** The no-op default: no tax collected. */
    TaxCalculator NONE = (currency, country, taxable) -> BigDecimal.ZERO;

    /**
     * @param currency ISO 4217 code of the quote
     * @param country  ISO alpha-2 ship-to country
     * @param taxable  the taxable amount (product plus shipping and handling)
     * @return the tax to add, zero or more
     */
    BigDecimal tax(String currency, String country, BigDecimal taxable);
}
