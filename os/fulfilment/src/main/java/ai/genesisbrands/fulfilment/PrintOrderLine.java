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
 * One line of a {@link PrintOrder}: a resource, its quantity and options, the client's price,
 * and where {@code PrintRouter} sent it. {@code partnerId}, {@code partnerSku},
 * {@code partnerRef} and {@code partnerCost} are admin-only and never part of a client DTO.
 * {@code status} uses the {@link PrintOrder} status constants.
 */
@Entity
@Table(name = "print_order_lines", indexes = {
    @Index(name = "idx_print_order_lines_order", columnList = "order_id"),
    @Index(name = "idx_print_order_lines_partner_ref", columnList = "partner_id, partner_ref")})
@Data
@NoArgsConstructor
public class PrintOrderLine {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(name = "resource_id", nullable = false, length = 36)
    private String resourceId;

    @Column(name = "template_id", nullable = false, length = 36)
    private String templateId;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "options_json", columnDefinition = "TEXT")
    private String optionsJson;

    @Column(name = "unit_price", precision = 12, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "line_total", precision = 12, scale = 2)
    private BigDecimal lineTotal;

    @Column(name = "partner_id", length = 40)
    private String partnerId;

    @Column(name = "partner_sku", length = 200)
    private String partnerSku;

    @Column(name = "partner_ref", length = 200)
    private String partnerRef;

    @Column(name = "partner_cost", precision = 12, scale = 2)
    private BigDecimal partnerCost;

    @Column(nullable = false, length = 24)
    private String status = PrintOrder.ORDERED;

    @Column(name = "tracking_number", length = 200)
    private String trackingNumber;

    @Column(name = "tracking_url", length = 1000)
    private String trackingUrl;

    @Column(length = 100)
    private String carrier;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
    }
}
