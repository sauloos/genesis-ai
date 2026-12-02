package ai.genesisbrands.repository;

import ai.genesisbrands.model.FreeRunLog;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;

public interface FreeRunLogRepository extends JpaRepository<FreeRunLog, String> {
    long countByIpAndCreatedAtAfter(String ip, Instant since);
}
