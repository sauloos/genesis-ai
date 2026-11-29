package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Server-side record that a client approved a proof inside a Consultant chat: the Consultant's
 * {@code approve_proof} tool writes one after the client said yes. {@code place_order} in chat
 * refuses unless the resource's current {@code proofApprovedAt} equals {@code proofApprovedAt}
 * here, so an approval made elsewhere, or one withdrawn by an options change, never counts.
 * {@code confirmation} keeps the client's own words as the audit trail.
 */
@Entity
@Table(name = "chat_proof_approvals", indexes = {
    @Index(name = "idx_chat_proof_approvals_res", columnList = "client_ref, resource_id")})
@Data
@NoArgsConstructor
public class ChatProofApproval {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "client_ref", nullable = false, length = 120)
    private String clientRef;

    @Column(name = "resource_id", nullable = false, length = 36)
    private String resourceId;

    /** The resource's {@code proofApprovedAt} this approval produced. */
    @Column(name = "proof_approved_at", nullable = false)
    private Instant proofApprovedAt;

    @Column(length = 1000)
    private String confirmation;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
    }
}
