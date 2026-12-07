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
 * A client's shopping basket for print products: one per client and brand (the workspace the
 * client has open, {@link WorkspaceScope}). Its lines are {@link BasketLine} rows. A basket never
 * stores a price: prices are worked out on every view and quoted again at checkout. Plans and
 * packages have their own checkout and never go in here.
 */
@Entity
@Table(name = "baskets", indexes = {
    @Index(name = "uq_baskets_client_brand", columnList = "client_ref, brand_ref", unique = true)})
@Data
@NoArgsConstructor
public class Basket {

    /** {@link #brandRef} of a tenant without workspaces: one basket per client. */
    public static final String NO_BRAND = "";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    /** The workspace (brand) id, or {@link #NO_BRAND}. */
    @Column(name = "brand_ref", nullable = false, length = 120)
    private String brandRef = NO_BRAND;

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
