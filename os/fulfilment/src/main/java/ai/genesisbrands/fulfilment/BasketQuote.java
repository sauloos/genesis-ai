package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A checkout quote for a whole basket: every active line priced together, valid until
 * {@code expiresAt} (the same time to live as a single product's quote). {@code linesJson}
 * snapshots each line (quantity, options, prices, which maker ships it), so checkout can refuse a
 * basket that changed since. The maker names are admin-only and never leave the server.
 * {@code orderId} is set once the quote is used.
 */
@Entity
@Table(name = "basket_quotes", indexes = {
    @Index(name = "idx_basket_quotes_basket", columnList = "basket_id, created_at")})
@Data
@NoArgsConstructor
public class BasketQuote {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "basket_id", nullable = false, length = 36)
    private String basketId;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(name = "shipping_address_id", length = 36)
    private String shippingAddressId;

    @Column(length = 2)
    private String country;

    @Column(nullable = false, length = 3)
    private String currency;

    /** The priced lines, a list of {@code BasketService.QuotedLine} as JSON. */
    @Column(name = "lines_json", columnDefinition = "TEXT")
    private String linesJson;

    @Column(precision = 12, scale = 2)
    private BigDecimal subtotal;

    @Column(precision = 12, scale = 2)
    private BigDecimal shipping;

    @Column(precision = 12, scale = 2)
    private BigDecimal tax;

    /** Before print credit: what the order's total will be. */
    @Column(name = "order_total", precision = 12, scale = 2)
    private BigDecimal orderTotal;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "order_id", length = 36)
    private String orderId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void prePersist() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
    }
}
