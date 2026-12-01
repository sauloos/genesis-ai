package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * A usage link: one of the client's products ({@link ClientResource}) depends on one Brand kit
 * item ({@code logo}, {@code colours}, {@code typography}, {@code words}), pinned to the version of
 * that item its artwork was made from. Drives "Used in N products", the delete guard and the
 * "your logo changed" review. One row per product and item.
 */
@Entity
@Table(name = "product_usages",
    uniqueConstraints = @UniqueConstraint(name = "uq_product_usage", columnNames = {"resource_id", "kit_item"}),
    indexes = @Index(name = "idx_product_usages_client", columnList = "client_ref, kit_item"))
@Data
@NoArgsConstructor
public class ProductUsage {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(name = "resource_id", nullable = false, length = 36)
    private String resourceId;

    @Column(name = "kit_item", nullable = false, length = 60)
    private String kitItem;

    /** The item's fingerprint when the artwork was made; compared with the current one. */
    @Column(name = "item_version", length = 64)
    private String itemVersion;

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
