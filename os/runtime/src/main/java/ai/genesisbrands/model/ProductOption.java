package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "product_options")
@Data
@NoArgsConstructor
public class ProductOption {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "product_id", nullable = false, length = 36)
    private String productId;

    @Column(nullable = false)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "price_cents", nullable = false)
    private long priceCents;

    @Column(nullable = false)
    private String currency = "usd";

    @Column(name = "billing_interval")
    private String billingInterval;

    @Column(name = "features_json", columnDefinition = "TEXT")
    private String featuresJson;

    /** Optional tag a tenant maps to what the purchase grants (e.g. "package.basic", "plan.pro").
     *  Core only carries it from the catalogue through the cart and payment to the tenant's
     *  {@code PaymentCompletionTrigger}; it never interprets it. */
    @Column(name = "grant_key", length = 100)
    private String grantKey;

    /**
     * Which ability tier to apply for the first {@link #honeymoonDays} after purchase.
     * Null means no honeymoon — the subscription tier (or grace) applies immediately.
     * Core carries this through the cart to the tenant; {@code AbilityEntitlements} interprets it.
     */
    @Column(name = "honeymoon_tier_key", length = 50)
    private String honeymoonTierKey;

    /** How many days the honeymoon tier applies after purchase. Default 30. Only meaningful when {@link #honeymoonTierKey} is set. */
    @Column(name = "honeymoon_days", nullable = false, columnDefinition = "INTEGER NOT NULL DEFAULT 30")
    private int honeymoonDays = 30;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
