package ai.genesisbrands.repository;

import ai.genesisbrands.model.ConsultantThread;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ConsultantThreadRepository extends JpaRepository<ConsultantThread, String> {
    List<ConsultantThread> findByClientUserIdOrderByUpdatedAtDesc(String clientUserId);
    List<ConsultantThread> findByEngagementIdOrderByUpdatedAtDesc(String engagementId);
    Optional<ConsultantThread> findByIdAndClientUserId(String id, String clientUserId);
}
