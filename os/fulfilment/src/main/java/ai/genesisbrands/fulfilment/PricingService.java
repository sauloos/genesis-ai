package ai.genesisbrands.fulfilment;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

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
     * @param lineTotal  {@code unitPrice × (quantity − freeUnits)}, after volume and tier discounts
     * @param freeUnits  units given free by a kit perk (first order of a kit item only)
     */
    record QuoteLine(String resourceId, int quantity, BigDecimal unitPrice, BigDecimal lineTotal, int freeUnits) {
        public QuoteLine(String resourceId, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
            this(resourceId, quantity, unitPrice, lineTotal, 0);
        }
    }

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
     * A priced line with what a basket needs to group it into parcels.
     *
     * @param quote     the quote (its {@code id} is null when it was not kept)
     * @param parcelRef which maker ships it, or null when priced from the estimate. Server-side
     *                  only: it names a partner, so a client DTO may carry at most an opaque hash of it
     * @param minDays   fastest expected delivery in days, or null when unknown
     * @param maxDays   slowest expected delivery in days, or null when unknown
     */
    record Estimate(Quote quote, String parcelRef, Integer minDays, Integer maxDays) {}

    /**
     * Prices one resource for a basket. {@code keep} false prices without storing a quote (a live
     * basket view); {@code kitPerk} false withholds the kit's free units (they are already given to
     * another basket line of the same product). The default keeps nothing extra and knows no parcel.
     */
    default Estimate estimate(ClientResource resource, int quantity, String country, boolean keep, boolean kitPerk) {
        return new Estimate(quote(resource, quantity, country), null, null, null);
    }

    /**
     * The "from" unit price for a template: one unit at the smallest quantity, no shipping,
     * from the template's admin-set base cost estimate (stream P).
     *
     * @param template the template
     * @param currency ISO 4217 code
     * @return the price, or empty for a digital-only template or one with no cost estimate
     */
    Optional<BigDecimal> fromPrice(PrintTemplate template, String currency);

    /**
     * Looks up a quote handed out earlier, so an order can reference it by id. Stream P overrides
     * this with its quote store; the default finds nothing, which makes ordering refuse every quote.
     *
     * @param quoteId the {@link Quote#id()}
     * @return the quote, or empty when unknown (expiry is checked by the caller from {@code expiresAt})
     */
    default Optional<Quote> findQuote(String quoteId) {
        return Optional.empty();
    }
}
