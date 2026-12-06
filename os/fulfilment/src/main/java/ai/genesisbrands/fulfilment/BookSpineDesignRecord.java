package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * The spine a designer agent made for one book file ({@code BookSpineDesigner}), kept so every
 * photo, page and order of that file prints the same spine. {@code sourceHash} is the SHA-256 of
 * the file it was designed for: a new file gets a new spine. Kept apart from {@link ClientAsset}
 * so saving a design never changes the asset's own version.
 */
@Entity
@Table(name = "book_spine_designs")
@Data
@NoArgsConstructor
public class BookSpineDesignRecord {

    /** The asset id. */
    @Id
    @Column(name = "asset_id", length = 36)
    private String assetId;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(name = "source_hash", nullable = false, length = 64)
    private String sourceHash;

    /** The design as the agent gave it, after checks (colours, logo version, words). */
    @Column(name = "design_json", nullable = false, columnDefinition = "TEXT")
    private String designJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }
}
