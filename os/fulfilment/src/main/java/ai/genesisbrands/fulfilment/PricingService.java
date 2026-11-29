package ai.genesisbrands.fulfilment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Prices client resources from partner cost and the admin's {@link PricingRule}s (markup,
 * handling fee, volume tiers, tier discount, minimum gross margin). Stream P builds it.
 * Quotes are what the client sees and accepts; partner costs never appear in them.
 */
public interface PricingService {

    /**
     * A priced quote, valid until {@code expiresAt}. An order references it by {@code id}.
     *
     * @param id        quote id, stored on {@link PrintOrder#getQuoteId()}
     * @param expiresAt when the price stops being honoured
     * @param lines     one priced line per resource
     * @param shipping  shipping charged to the client
     * @param tax       tax charged to the client (zero when tax is not collected)
     * @param total     the client's total
     * @param currency  ISO 4217 code
     */
    record Quote(String id, Instant expiresAt, List<QuoteLine> lines, BigDecimal shipping,
                 BigDecimal tax, BigDecimal total, String currency) {}

    /**
     * One priced line.
     *
     * @param resourceId the {@link ClientResource#getId()}
     * @param quantity   units ordered
     * @param unitPrice  the client's unit price
     * @param lineTotal  {@code unitPrice × quantity}, after volume and tier discounts
     */
    record QuoteLine(String resourceId, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {}

    /**
     * Prices one resource.
     *
     * @param resource the client's resource (its template and options)
     * @param quantity units wanted
     * @param country  ISO alpha-2 ship-to country, used for routing and shipping
     * @return the quote
     * @throws IllegalArgumentException when the template is digital-only or no partner can make it
     */
    Quote quote(ClientResource resource, int quantity, String country);

    /**
     * The "from" unit price for a template: one unit at the smallest quantity, no shipping,
     * from the template's admin-set base cost estimate (stream P).
     *
     * @param template the template
     * @param currency ISO 4217 code
     * @return the price, or empty for a digital-only template or one with no cost estimate
     */
    java.util.Optional<BigDecimal> fromPrice(PrintTemplate template, String currency);
}
