package ai.genesisbrands.platform.print;

import java.util.Map;
import java.util.Optional;

/**
 * A print-on-demand partner (Gelato, Cloudprinter, Printful, ...) that produces and ships the
 * physical goods behind a client's order. A partner module ({@code os/print-partners/<id>})
 * ships one bean of this type and nothing else: the runtime (os/fulfilment) owns templates,
 * pricing, routing ({@code PrintRouter}), the order hold and cancel window, payment, idempotency,
 * storage and retries, and never knows which partner it talks to.
 * <p>
 * Clients never see a partner: its name, its SKUs and its costs are admin-only. Every amount a
 * partner returns is <em>cost</em>; the client's price is computed by {@code PricingService}.
 * <p>
 * A partner is inert until its credentials ({@code genesis.print-partners.<id>.*}) are set
 * ({@link #configured()}), and offers a sandbox mode for testing without real production.
 * Failures surface as {@link PrintPartnerException}, with {@code retryable} set when a later
 * attempt may succeed.
 */
public interface PrintPartner {

    /** Stable id used in config keys, routing rules and stored rows, e.g. {@code gelato}. */
    String partnerId();

    /** Name shown on admin pages only (never to clients), e.g. "Gelato". */
    String displayName();

    /** False until the partner's credentials are configured; the router then never picks it. */
    boolean configured();

    /** True when the partner runs against its sandbox (no real production or charges). */
    default boolean sandbox() {
        return false;
    }

    /**
     * Whether this partner can make the given partner SKU and ship it to the given country.
     *
     * @param templateSku the partner's own product SKU, from the template's per-partner SKU mapping
     * @param country     ISO 3166-1 alpha-2 destination country code, e.g. {@code GB}, {@code US}
     */
    boolean supports(String templateSku, String country);

    /**
     * Prices an order before it is placed. Returns the partner's <em>cost</em> (production plus
     * shipping), never shown to the client. No side effects at the partner.
     *
     * @param order the order as it would be submitted; {@link PartnerOrder#idempotencyKey()} may be null
     * @throws PrintPartnerException when the partner refuses (unsupported SKU, address) or fails
     */
    PartnerQuote quote(PartnerOrder order);

    /**
     * Submits an order for production. The runtime calls it only after the client paid and the
     * hold window passed. Must be idempotent on {@link PartnerOrder#idempotencyKey()}: a repeat
     * call with the same key returns the original order's status instead of creating a second
     * order (pass the key to the partner's own idempotency mechanism where it has one).
     *
     * @return the partner's status of the new order, carrying its reference
     * @throws PrintPartnerException with {@code retryable} set for timeouts, rate limits and 5xx
     */
    PartnerStatus submit(PartnerOrder order);

    /**
     * Reads the current status of an order this partner accepted.
     *
     * @param partnerRef the reference {@link #submit} returned in {@link PartnerStatus#partnerRef()}
     */
    PartnerStatus status(String partnerRef);

    /**
     * Asks the partner to cancel an order. Partners usually allow it only before production.
     *
     * @param partnerRef the order's partner reference
     * @return true when the partner cancelled it, false when it is too late
     * @throws PrintPartnerException when the call itself fails
     */
    boolean cancel(String partnerRef);

    /**
     * Parses (and verifies the signature of) a webhook the partner sent about one of its orders.
     * The runtime receives the HTTP call at its own endpoint and hands over headers and raw body.
     *
     * @param headers request headers, names as received (look up case-insensitively)
     * @param body    the raw request body, unparsed, so signatures can be checked
     * @return the status update, or empty for a webhook that carries none (pings, other events)
     * @throws PrintPartnerException (not retryable) when the signature does not verify
     */
    default Optional<PartnerStatus> parseWebhook(Map<String, String> headers, String body) {
        return Optional.empty();
    }
}
