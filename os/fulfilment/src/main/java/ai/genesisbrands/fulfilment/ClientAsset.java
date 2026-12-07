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
 * One stored asset in a client's brand kit (a business card design, a flyer, a pattern tile).
 * The library merges these with the tenant's {@code ClientWorkspaceProvider} items.
 * <p>
 * {@code clientRef} is an opaque client reference (today the client user id); it is never a
 * tenant model. Bytes live in blob storage through {@link ClientAssetStore}; the row keeps only
 * their storage keys, in {@code formatsJson} (a JSON list of {@link ClientAssetStore.StoredFormat}).
 */
@Entity
@Table(name = "client_assets", indexes = {
    @Index(name = "idx_client_assets_client", columnList = "client_ref, created_at"),
    @Index(name = "idx_client_assets_derived", columnList = "derived_from")})
@Data
@NoArgsConstructor
public class ClientAsset {

    /** Being produced, or a mockup the client has not adopted yet. */
    public static final String STAGE_DRAFT = "DRAFT";
    /** Finished and downloadable. */
    public static final String STAGE_READY = "READY";
    /** Hidden from the library by default, kept for history and reorders. */
    public static final String STAGE_ARCHIVED = "ARCHIVED";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    /** Asset kind, as an agent declares it in {@code CoreAgent.producesAssetKinds()} (e.g. {@code business-card}). */
    @Column(nullable = false, length = 60)
    private String kind;

    @Column(length = 200)
    private String label;

    /** JSON list of {@link ClientAssetStore.StoredFormat} ({@code key}, {@code mime}, {@code storageKey}). */
    @Column(name = "formats_json", columnDefinition = "TEXT")
    private String formatsJson;

    /** Storage key of the preview image (PNG), or null. */
    @Column(name = "preview_key", length = 500)
    private String previewKey;

    /** The {@link ClientAsset#id} this asset was made from (the logo behind a business card), or null. */
    @Column(name = "derived_from", length = 36)
    private String derivedFrom;

    /** The {@link PrintTemplate#getId()} it was laid out on, or null. */
    @Column(name = "template_id", length = 36)
    private String templateId;

    /** The agent id that produced it, or null for an uploaded or provider-sourced asset. */
    @Column(name = "produced_by", length = 64)
    private String producedBy;

    @Column(nullable = false, length = 20)
    private String stage = STAGE_DRAFT;

    /**
     * The client's workspace (for Genesis Brands, the brand) this was made in, from
     * {@code ClientWorkspaceProvider.spaces}; null when the tenant has none or for rows made
     * before tagging (the library then infers it from when the row was made).
     */
    @Column(name = "workspace_id", length = 200)
    private String workspaceId;

    /** What the proof reviewer still doubted after the last revision, or null when it passed. */
    @Column(name = "review_note", length = 500)
    private String reviewNote;

    /**
     * The details a requested change asked for that the designer left out because the client has
     * not given them (JSON array of short plain names, e.g. ["flavour notes"]); null when none.
     */
    @Column(name = "left_out_json", length = 1000)
    private String leftOutJson;

    /** How much of the requested change this round made: "all", "some" or "none"; null when unknown or no change. */
    @Column(name = "change_made", length = 10)
    private String changeMade;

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
