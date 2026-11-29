package ai.genesisbrands.quota;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface QuotaUsageRepository extends JpaRepository<QuotaUsage, Long> {

    /** All rows for a given counter key and window (used by admin usage view). */
    List<QuotaUsage> findAllByCounterKeyAndWindowStart(String counterKey, Instant windowStart);

    Optional<QuotaUsage> findByClientUserIdAndCounterKeyAndWindowStart(
            String clientUserId, String counterKey, Instant windowStart);

    /** Sum of counts for a client + key across all windows (used for rollover look-back). */
    @Query("SELECT COALESCE(SUM(u.count), 0) FROM QuotaUsage u " +
           "WHERE u.clientUserId = :clientUserId AND u.counterKey = :counterKey " +
           "AND u.windowStart >= :since")
    long sumSince(@Param("clientUserId") String clientUserId,
                  @Param("counterKey") String counterKey,
                  @Param("since") Instant since);

    /** Upsert: increment count by delta, insert row if absent. */
    @Modifying
    @Query(value = """
        INSERT INTO quota_usage (client_user_id, counter_key, window_start, count, updated_at)
        VALUES (:clientUserId, :counterKey, :windowStart, :delta, NOW())
        ON CONFLICT (client_user_id, counter_key, window_start)
        DO UPDATE SET count = quota_usage.count + :delta, updated_at = NOW()
        """, nativeQuery = true)
    void upsertIncrement(@Param("clientUserId") String clientUserId,
                         @Param("counterKey") String counterKey,
                         @Param("windowStart") Instant windowStart,
                         @Param("delta") long delta);
}
