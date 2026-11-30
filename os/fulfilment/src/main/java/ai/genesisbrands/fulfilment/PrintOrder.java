package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A client's print order. Its lines are {@link PrintOrderLine} rows (by {@code orderId}); each
 * line is routed to its own partner. Status moves
 * {@code ORDERED → SENT_TO_PARTNER → IN_PRODUCTION → SHIPPED → DELIVERED}, or {@code CANCELLED}.
 * <p>
 * An order is held until {@code holdUntil} (one hour: the client's cancel window) before it is
 * submitted. {@code idempotencyKey} is unique, so a repeated place call never creates a second
 * order. Amounts are the client's prices; partner costs live only on the lines, admin-only.
 * {@code shipToJson} snapshots the address at order time (a {@code ShipTo} as JSON), so later
 * edits to the saved {@link ShippingAddress} do not change a placed order.
 */
@Entity
@Table(name = "print_orders", indexes = {
    @Index(name = "idx_print_orders_client", columnList = "client_ref, created_at"),
    @Index(name = "idx_print_orders_due", columnList = "status, hold_until"),
    @Index(name = "uq_print_orders_idem", columnList = "idempotency_key", unique = true)})
@Data
@NoArgsConstructor
public class PrintOrder {

    public static final String ORDERED = "ORDERED";
    public static final String SENT_TO_PARTNER = "SENT_TO_PARTNER";
    public static final String IN_PRODUCTION = "IN_PRODUCTION";
    public static final String SHIPPED = "SHIPPED";
    public static final String DELIVERED = "DELIVERED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(nullable = false, length = 24)
    private String status = ORDERED;

    @Column(name = "idempotency_key", nullable = false, length = 120)
    private String idempotencyKey;

    /** The {@code PricingService.Quote#id()} the client accepted. */
    @Column(name = "quote_id", length = 64)
    private String quoteId;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(precision = 12, scale = 2)
    private BigDecimal subtotal;

    @Column(precision = 12, scale = 2)
    private BigDecimal shipping;

    @Column(precision = 12, scale = 2)
    private BigDecimal tax;

    @Column(precision = 12, scale = 2)
    private BigDecimal total;

    /** Print credit used toward {@link #total}; the card is charged the rest. Null means none. */
    @Column(name = "credit_applied", precision = 12, scale = 2)
    private BigDecimal creditApplied;

    /** {@link #paymentRef} of an order paid entirely with print credit: there is nothing to charge or refund. */
    public static final String CREDIT_ONLY_PAYMENT = "print-credit";

    @Column(name = "shipping_address_id", length = 36)
    private String shippingAddressId;

    @Column(name = "ship_to_json", columnDefinition = "TEXT")
    private String shipToJson;

    /** Payment reference from {@code PaymentService} (Stripe payment intent id), or null before payment. */
    @Column(name = "payment_ref", length = 200)
    private String paymentRef;

    @Column(name = "hold_until")
    private Instant holdUntil;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    /** The connector key that placed this order, or null for a dashboard or Consultant order. Counts toward that key's spending cap. */
    @Column(name = "connector_key_id", length = 36)
    private String connectorKeyId;

    @Column(columnDefinition = "TEXT")
    private String error;

    /** How many times submission to a partner was attempted (retry backoff); null counts as zero. */
    @Column(name = "submit_attempts")
    private Integer submitAttempts;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
