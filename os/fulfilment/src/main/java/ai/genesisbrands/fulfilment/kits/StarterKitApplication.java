package ai.genesisbrands.fulfilment.kits;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * One kit item applied to one client (stream P). It makes {@code apply} idempotent per client and
 * kit (unique on client, kit and item) and is the job record for DIGITAL items:
 * <ul>
 *   <li>DRAFT item: created {@link #DONE} with {@code resourceId} set.</li>
 *   <li>DIGITAL item: created {@link #PENDING}. When a {@code KitAssetGenerator} bean exists it runs
 *       at once and the row becomes {@link #DONE} (with {@code assetId}) or {@link #FAILED}
 *       (with {@code error}); {@code apply} retries PENDING and FAILED rows.</li>
 * </ul>
 */
@Entity
@Table(name = "starter_kit_applications",
    uniqueConstraints = @UniqueConstraint(name = "uq_kit_application", columnNames = {"client_ref", "kit_id", "item_id"}),
    indexes = @Index(name = "idx_kit_applications_status", columnList = "status"))
@Data
@NoArgsConstructor
public class StarterKitApplication {

    public static final String PENDING = "PENDING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    @Id
    @Column(length = 36)
    private String id = UUID.randomUUID().toString();

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(name = "kit_id", nullable = false, length = 36)
    private String kitId;

    @Column(name = "item_id", nullable = false, length = 36)
    private String itemId;

    @Column(nullable = false, length = 10)
    private String kind;

    @Column(nullable = false, length = 10)
    private String status = PENDING;

    @Column(name = "resource_id", length = 36)
    private String resourceId;

    @Column(name = "asset_id", length = 36)
    private String assetId;

    @Column(length = 500)
    private String error;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at")
    private Instant updatedAt = Instant.now();
}
