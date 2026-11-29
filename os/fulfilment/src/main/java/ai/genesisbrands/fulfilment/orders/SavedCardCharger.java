package ai.genesisbrands.fulfilment.orders;

/**
 * DEFERRED seam: an off-session charge of the client's saved Stripe card. {@code PaymentService}
 * only offers Checkout sessions tied to a flow's cart, which cannot charge without the client
 * present, so in TEST and LIVE payment mode ordering stays unavailable until an app (or a later
 * slice) supplies a bean of this type. MOCK mode needs none.
 */
public interface SavedCardCharger {

    /** Charges the saved card off-session; returns the payment reference (for example a payment intent id). */
    String charge(String clientRef, long amountCents, String currency, String idempotencyKey, String description);

    /** Refunds a charge made by {@link #charge}. */
    void refund(String paymentRef, String reason);
}
