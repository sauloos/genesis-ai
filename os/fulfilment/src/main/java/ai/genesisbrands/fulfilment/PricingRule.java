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
 * An admin-managed pricing rule, read by {@link PricingService}. One row per scope:
 * <ul>
 *   <li>{@link #SCOPE_CATEGORY} ({@code scopeKey} = template category, {@code *} = default):
 *       {@code markupPercent}, {@code handlingFee}, {@code minGrossMarginPercent},
 *       {@code rushPercent} and {@code volumeTiersJson} (a JSON list of
 *       {@code { minQty, discountPercent }}).</li>
 *   <li>{@link #SCOPE_TIER} ({@code scopeKey} = subscription tier code): {@code discountPercent}.</li>
 * </ul>
 * Fields that do not apply to a scope stay null.
 */
@Entity
@Table(name = "pricing_rules", indexes = {
    @Index(name = "uq_pricing_rules_scope", columnList = "scope, scope_key", unique = true)})
@Data
@NoArgsConstructor
public class PricingRule {

    public static final String SCOPE_CATEGORY = "CATEGORY";
    public static final String SCOPE_TIER = "TIER";

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 20)
    private String scope = SCOPE_CATEGORY;

    @Column(name = "scope_key", nullable = false, length = 60)
    private String scopeKey;

    @Column(name = "markup_percent", precision = 7, scale = 2)
    private BigDecimal markupPercent;

    @Column(name = "handling_fee", precision = 12, scale = 2)
    private BigDecimal handlingFee;

    @Column(name = "min_gross_margin_percent", precision = 7, scale = 2)
    private BigDecimal minGrossMarginPercent;

    @Column(name = "rush_percent", precision = 7, scale = 2)
    private BigDecimal rushPercent;

    @Column(name = "volume_tiers_json", columnDefinition = "TEXT")
    private String volumeTiersJson;

    @Column(name = "discount_percent", precision = 7, scale = 2)
    private BigDecimal discountPercent;

    /** ISO 4217 currency {@code handlingFee} is in, or null for the platform default. */
    @Column(length = 3)
    private String currency;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        updatedAt = Instant.now();
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
