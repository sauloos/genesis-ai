package ai.genesisbrands.platform.print;

import java.time.Instant;

/**
 * A partner's view of one order it accepted.
 *
 * @param partnerRef     the partner's own order reference
 * @param state          the partner-neutral state
 * @param trackingNumber carrier tracking number once shipped, or null
 * @param trackingUrl    carrier tracking link once shipped, or null
 * @param carrier        carrier name once shipped, or null
 * @param message        a partner note (why it failed or was cancelled), admin-facing, or null
 * @param updatedAt      when the partner last changed the order, or null when it does not say
 */
public record PartnerStatus(
    String partnerRef,
    State state,
    String trackingNumber,
    String trackingUrl,
    String carrier,
    String message,
    Instant updatedAt
) {

    /**
     * Partner-neutral order states. os/fulfilment maps them onto {@code PrintOrder} statuses
     * ({@code SENT_TO_PARTNER → IN_PRODUCTION → SHIPPED → DELIVERED | CANCELLED}).
     */
    public enum State {
        /** Accepted by the partner, not yet in production. */
        RECEIVED,
        IN_PRODUCTION,
        SHIPPED,
        DELIVERED,
        CANCELLED,
        /** The partner could not make or ship it; see {@link PartnerStatus#message()}. */
        FAILED
    }

    public static PartnerStatus of(String partnerRef, State state) {
        return new PartnerStatus(partnerRef, state, null, null, null, null, null);
    }
}
