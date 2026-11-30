package ai.genesisbrands.repository;

import ai.genesisbrands.model.ConsultantAction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

public interface ConsultantActionRepository extends JpaRepository<ConsultantAction, String> {

    List<ConsultantAction> findByClientUserIdAndStatusOrderByCreatedAtAsc(String clientUserId, String status);

    /** Moves one action out of {@code from}; 0 when someone else already did (a double click, a second tab). */
    @Modifying
    @Transactional
    @Query("update ConsultantAction a set a.status = :to, a.decidedAt = :at where a.id = :id and a.clientUserId = :client and a.status = :from")
    int transition(@Param("id") String id, @Param("client") String clientUserId,
                   @Param("from") String from, @Param("to") String to, @Param("at") Instant at);
}
