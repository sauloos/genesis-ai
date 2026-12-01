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

import java.time.Instant;
import java.util.UUID;

/**
 * An admin-managed product template a client asset can be put on (a 85×55mm business card, a
 * 1000×2000mm roll-up banner, a tee front). Templates are data: nothing in code lists them.
 * <p>
 * JSON columns (TEXT):
 * <ul>
 *   <li>{@code sectorTagsJson}: list of sector tags the gallery filters by; empty means every sector.</li>
 *   <li>{@code printSpecJson}: {@code { trim: {w, h, unit}, bleed, dpi, colourMode, printAreas: [{key, x, y, w, h}], decoration, threads }}.
 *       {@code decoration} is {@code print} (default) or {@code embroidery}; see {@code render.Decoration}.</li>
 *   <li>{@code optionsSchemaJson}: the client's choices: {@code { sizes[], stocks[], colours[], quantityTiers[] }}.</li>
 *   <li>{@code mockupsJson}: list of {@code { key, imageKey, printArea, transform }} base images for mockups.</li>
 *   <li>{@code partnerSkusJson}: map of partner id to that partner's SKU (admin-only, never sent to clients).</li>
 *   <li>{@code partnerVariantsJson}: per partner, the SKU and options for each colour and size (admin-only).</li>
 * </ul>
 */
@Entity
@Table(name = "print_templates", indexes = {
    @Index(name = "idx_print_templates_category", columnList = "category, active"),
    @Index(name = "idx_print_templates_kind", columnList = "asset_kind")})
@Data
@NoArgsConstructor
public class PrintTemplate {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 200)
    private String name;

    /** Grouping and pricing category, e.g. {@code stationery}, {@code signage}, {@code apparel}. */
    @Column(nullable = false, length = 60)
    private String category;

    /** The asset kind laid out on this template (e.g. {@code business-card}); matches an agent's {@code producesAssetKinds()}. */
    @Column(name = "asset_kind", length = 60)
    private String assetKind;

    @Column(name = "sector_tags_json", columnDefinition = "TEXT")
    private String sectorTagsJson;

    @Column(nullable = false)
    private boolean active = true;

    /** True for a template that is never printed (social kit, office templates): no partner SKUs, no pricing. */
    @Column(name = "digital_only", nullable = false)
    private boolean digitalOnly = false;

    @Column(name = "print_spec_json", columnDefinition = "TEXT")
    private String printSpecJson;

    @Column(name = "options_schema_json", columnDefinition = "TEXT")
    private String optionsSchemaJson;

    @Column(name = "mockups_json", columnDefinition = "TEXT")
    private String mockupsJson;

    /** The agent id that produces designs for this template. */
    @Column(name = "produced_by", length = 64)
    private String producedBy;

    @Column(name = "partner_skus_json", columnDefinition = "TEXT")
    private String partnerSkusJson;

    /** Admin-only: which partner SKU/options make each colour and size; see {@code PartnerVariants}. */
    @Column(name = "partner_variants_json", columnDefinition = "TEXT")
    private String partnerVariantsJson;

    /**
     * Admin-set unit cost estimate per currency, a JSON map such as {@code {"USD": 4.50, "GBP": 3.60}}
     * (added by stream P). Used for "from" prices and when no print partner is configured.
     * Admin-only, never sent to clients.
     */
    @Column(name = "base_cost_json", columnDefinition = "TEXT")
    private String baseCostJson;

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
