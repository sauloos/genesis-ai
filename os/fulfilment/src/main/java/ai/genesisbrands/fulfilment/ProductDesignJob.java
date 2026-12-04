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
 * One product design run that a client's own app or model asked for through a connector: a new
 * draft ({@link #CREATE}) or a round of changes ({@link #CHANGE}). The design itself runs through
 * the same pipeline as the Shop ({@code ProductDrafts}); this row only lets the caller start it
 * and poll, since a design takes minutes. {@code productId} is set once a draft exists. Always
 * looked up with the client, so one client never sees another's jobs.
 */
@Entity
@Table(name = "product_design_jobs", indexes = {
    @Index(name = "idx_product_design_jobs_client", columnList = "client_ref, created_at")})
@Data
@NoArgsConstructor
public class ProductDesignJob {

    public static final String CREATE = "CREATE";
    public static final String CHANGE = "CHANGE";

    public static final String RUNNING = "RUNNING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    /** The connector key that started it (audit). */
    @Column(name = "connector_key_id", length = 36)
    private String connectorKeyId;

    @Column(nullable = false, length = 16)
    private String op;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "template_id", length = 64)
    private String templateId;

    /** The product (a {@link ClientResource}); null until a new draft exists. */
    @Column(name = "product_id", length = 36)
    private String productId;

    /** The note to the designer (CREATE) or what to change (CHANGE). */
    @Column(length = 2000)
    private String note;

    /** The chosen options as JSON ({@code colour}, {@code colours}, {@code stock}). */
    @Column(name = "options_json", length = 2000)
    private String optionsJson;

    /** Whether the run uses a design from the allowance (a new design, or a change past the included ones). */
    @Column(name = "uses_design")
    private Boolean usesDesign;

    @Column(length = 1000)
    private String error;

    /** The HTTP status a failed run would have answered (429 when no designs were left). */
    @Column(name = "error_status")
    private Integer errorStatus;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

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
