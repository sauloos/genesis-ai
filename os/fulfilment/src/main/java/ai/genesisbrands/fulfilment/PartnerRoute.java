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
 * An admin routing rule read by {@link PrintRouter}: for template {@code category} (or {@code *})
 * shipping to {@code country} (ISO alpha-2, or {@code *}), try the partners in
 * {@code partnerIdsJson} (a JSON list of {@code PrintPartner.partnerId()}) in order. The most
 * specific active rule wins (exact category + country, then category + {@code *}, then
 * {@code *} + country, then {@code *} + {@code *}); {@code priority} breaks ties, lowest first.
 */
@Entity
@Table(name = "partner_routes", indexes = {
    @Index(name = "idx_partner_routes_match", columnList = "category, country, active")})
@Data
@NoArgsConstructor
public class PartnerRoute {

    public static final String ANY = "*";

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, length = 60)
    private String category = ANY;

    @Column(nullable = false, length = 2)
    private String country = ANY;

    @Column(name = "partner_ids_json", columnDefinition = "TEXT")
    private String partnerIdsJson;

    @Column(nullable = false)
    private int priority = 0;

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
