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
 * One product in a {@link Basket}: a {@link ClientResource}, how many, and the line's own picks
 * (size, colour among the approved ones, rush) as sorted JSON. The same product with the same
 * picks is one line. {@code proofApprovedAtAdded} is the product's proof approval when it was
 * added, so a design changed since then shows as needing a fresh approval. No price is stored.
 */
@Entity
@Table(name = "basket_lines", indexes = {
    @Index(name = "idx_basket_lines_basket", columnList = "basket_id, created_at")})
@Data
@NoArgsConstructor
public class BasketLine {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "basket_id", nullable = false, length = 36)
    private String basketId;

    @Column(name = "resource_id", nullable = false, length = 36)
    private String resourceId;

    @Column(nullable = false)
    private int quantity;

    /** The line's own options ({@code size}, {@code colour}, {@code rush}), sorted by key; "{}" for none. */
    @Column(name = "options_json", columnDefinition = "TEXT")
    private String optionsJson;

    @Column(name = "saved_for_later", nullable = false)
    private boolean savedForLater;

    @Column(name = "proof_approved_at_added")
    private Instant proofApprovedAtAdded;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    void prePersist() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void preUpdate() {
        updatedAt = Instant.now();
    }
}
