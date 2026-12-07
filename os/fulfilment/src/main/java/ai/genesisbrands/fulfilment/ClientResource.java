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
 * A client's asset set up as an orderable product: the derived asset, the template it sits on
 * and the client's option choices ({@code optionsJson}: size, stock, colour, quantity).
 * Status moves {@code DRAFT → PROOF_READY → APPROVED → ORDERED}; an order needs an approved
 * proof ({@code proofApprovedAt}).
 */
@Entity
@Table(name = "client_resources", indexes = {
    @Index(name = "idx_client_resources_client", columnList = "client_ref, created_at")})
@Data
@NoArgsConstructor
public class ClientResource {

    public static final String DRAFT = "DRAFT";
    public static final String PROOF_READY = "PROOF_READY";
    public static final String APPROVED = "APPROVED";
    public static final String ORDERED = "ORDERED";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    /** The derived {@link ClientAsset#getId()} that gets printed. */
    @Column(name = "asset_id", length = 36)
    private String assetId;

    @Column(name = "template_id", nullable = false, length = 36)
    private String templateId;

    @Column(name = "options_json", columnDefinition = "TEXT")
    private String optionsJson;

    @Column(nullable = false, length = 20)
    private String status = DRAFT;

    /**
     * The product photo the client picked in "Show it on…" ({@code ProductPhoto} id), shown first;
     * null: the usual order. Presentation only: never part of the options, the print file or the price.
     */
    @Column(name = "show_photo_id", length = 36)
    private String showPhotoId;

    /** The name the client gave the product; null keeps the default (the artwork's or template's). */
    @Column(length = 120)
    private String name;

    /**
     * The client's workspace (for Genesis Brands, the brand) this was made in, from
     * {@code ClientWorkspaceProvider.spaces}; null when the tenant has none or for rows made
     * before tagging (the library then infers it from when the row was made).
     */
    @Column(name = "workspace_id", length = 200)
    private String workspaceId;

    /**
     * Earlier design rounds of a draft, oldest first (a JSON list of asset ids), so the client can
     * go back to one. Cleared when the draft is accepted or discarded.
     */
    @Column(name = "rounds_json", columnDefinition = "TEXT")
    private String roundsJson;

    /** Rounds of changes made on the current design; each design includes a few before the next one is charged. */
    @Column(name = "changes_used")
    private Integer changesUsed;

    /**
     * What the client asked for when the draft was made ("a label for our Brazil, Cerrado
     * Mineiro"), so every later round of changes is designed with the same brief.
     */
    @Column(name = "instructions", columnDefinition = "TEXT")
    private String instructions;

    @Column(name = "proof_approved_at")
    private Instant proofApprovedAt;

    /**
     * Set when the client retires the product (My products): it leaves the shelf and can no longer
     * change or be ordered. Nothing is deleted; ordered artwork stays for the order history.
     */
    @Column(name = "retired_at")
    private Instant retiredAt;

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
