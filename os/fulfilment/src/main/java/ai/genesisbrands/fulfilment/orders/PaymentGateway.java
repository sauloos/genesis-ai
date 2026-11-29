package ai.genesisbrands.fulfilment.orders;

/** How an order is paid. The default implementation reuses the platform {@code PaymentService}. */
public interface PaymentGateway {

    /** A completed charge; {@code ref} is stored on {@code PrintOrder.paymentRef}. */
    record Charge(String ref) {}

    /**
     * Charges the client for an order, once per idempotency key.
     *
     * @throws OrderException when the card cannot be charged
     */
    Charge charge(String clientRef, long amountCents, String currency, String idempotencyKey, String description);

    /** Returns the money for a cancelled order. */
    void refund(String paymentRef, String reason);
}
