package ai.genesisbrands.fulfilment.pricing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A persisted quote (stream P). An order references it by id and honours it until
 * {@code expiresAt}. {@code partnerId}, {@code unitCost} and {@code costSource} are admin-only
 * and never appear in a client DTO (the {@code PricingService.Quote} record has no such fields).
 */
@Entity
@Table(name = "print_quotes", indexes = {
    @Index(name = "idx_print_quotes_client", columnList = "client_ref, created_at")})
@Data
@NoArgsConstructor
public class PrintQuote {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(name = "resource_id", nullable = false, length = 36)
    private String resourceId;

    @Column(nullable = false)
    private int quantity;

    @Column(length = 2)
    private String country;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(name = "unit_price", precision = 14, scale = 4)
    private BigDecimal unitPrice;

    @Column(name = "line_total", precision = 14, scale = 2)
    private BigDecimal lineTotal;

    /** Shipping plus handling charged to the client. */
    @Column(precision = 14, scale = 2)
    private BigDecimal shipping;

    @Column(precision = 14, scale = 2)
    private BigDecimal tax;

    @Column(precision = 14, scale = 2)
    private BigDecimal total;

    /** Units given free by a kit perk (first order of a kit item); {@code lineTotal} already excludes them. */
    @Column(name = "free_units")
    private Integer freeUnits;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    /** Admin-only: the partner whose cost was used, or null for the template estimate. */
    @Column(name = "partner_id", length = 64)
    private String partnerId;

    /** Admin-only: unit cost used. */
    @Column(name = "unit_cost", precision = 14, scale = 4)
    private BigDecimal unitCost;

    /** Admin-only: PARTNER or ESTIMATE. */
    @Column(name = "cost_source", length = 12)
    private String costSource;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
