package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;

/** Repository for {@link ChatProofApproval}; always filtered by the client. */
public interface ChatProofApprovalRepository extends JpaRepository<ChatProofApproval, String> {

    boolean existsByClientRefAndResourceIdAndProofApprovedAt(String clientRef, String resourceId, Instant proofApprovedAt);
}
