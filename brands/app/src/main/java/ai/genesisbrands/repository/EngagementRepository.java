package ai.genesisbrands.repository;

import ai.genesisbrands.model.Engagement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface EngagementRepository extends JpaRepository<Engagement, String> {
    List<Engagement> findAllByOrderByCreatedAtDesc();
    long countByStatus(Engagement.Status status);
    List<Engagement> findAllBySourceOrderByCreatedAtDesc(Engagement.Source source);
    List<Engagement> findAllByClientUserIdOrderByCreatedAtDesc(String clientUserId);
    Optional<Engagement> findFirstByStatusOrderByCreatedAtDesc(Engagement.Status status);
    List<Engagement> findAllByStatusOrderByCreatedAtDesc(Engagement.Status status);

    @Query("select e.id from Engagement e where e.status in :active and e.updatedAt < :cutoff")
    List<String> findStaleRunIds(@Param("active") Collection<Engagement.Status> active, @Param("cutoff") Instant cutoff);

    /**
     * Fails one engagement only if it is still in an active status and untouched since the cutoff,
     * in one statement, so a run that finishes between the lookup and this call is never overwritten.
     */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Engagement e set e.status = :failed, e.errorMessage = :message, e.updatedAt = :now "
        + "where e.id = :id and e.status in :active and e.updatedAt < :cutoff")
    int failIfStale(@Param("id") String id, @Param("failed") Engagement.Status failed,
                    @Param("active") Collection<Engagement.Status> active, @Param("message") String message,
                    @Param("now") Instant now, @Param("cutoff") Instant cutoff);

    /** Sets the registered name on these engagements only, so a running pipeline's save never races it. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Engagement e set e.legalName = :legalName where e.id in :ids")
    int setLegalName(@Param("ids") Collection<String> ids, @Param("legalName") String legalName);

    /** Writes the progress record and heartbeat only, so a step boundary never overwrites other fields. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Engagement e set e.progressJson = :json, e.heartbeatAt = :beat where e.id = :id")
    int updateProgress(@Param("id") String id, @Param("json") String json, @Param("beat") Instant beat);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Engagement e set e.heartbeatAt = :beat where e.id in :ids")
    int beat(@Param("ids") Collection<String> ids, @Param("beat") Instant beat);

    /** Active runs whose process stopped beating (but did beat once, so older runs fall to the slow sweeper). */
    @Query("select e.id from Engagement e where e.status in :active and e.heartbeatAt is not null and e.heartbeatAt < :cutoff")
    List<String> findDeadRunIds(@Param("active") Collection<Engagement.Status> active, @Param("cutoff") Instant cutoff);

    /** Active client runs that have not yet had the "taking longer" email. */
    @Query("select e from Engagement e where e.status in :active and e.source = :source and e.slowNoticeSentAt is null")
    List<Engagement> findRunsWithoutSlowNotice(@Param("active") Collection<Engagement.Status> active,
                                               @Param("source") Engagement.Source source);

    /** Claims the one-time "taking longer" email: true for exactly one caller, whichever replica. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Engagement e set e.slowNoticeSentAt = :now where e.id = :id and e.slowNoticeSentAt is null")
    int claimSlowNotice(@Param("id") String id, @Param("now") Instant now);

    /** Claims the one-time "finishing by hand" email to the client. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Engagement e set e.problemNoticeSentAt = :now where e.id = :id and e.problemNoticeSentAt is null")
    int claimProblemNotice(@Param("id") String id, @Param("now") Instant now);

    /** One replica wins the right to handle a dead run: its heartbeat is bumped only if still stale. */
    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Engagement e set e.heartbeatAt = :now where e.id = :id and e.status in :active "
        + "and e.heartbeatAt is not null and e.heartbeatAt < :cutoff")
    int claimDeadRun(@Param("id") String id, @Param("active") Collection<Engagement.Status> active,
                     @Param("cutoff") Instant cutoff, @Param("now") Instant now);

    List<Engagement> findAllByHandFinishAtIsNotNullAndStatusOrderByHandFinishAtAsc(Engagement.Status status);

    long countByHandFinishAtIsNotNullAndStatus(Engagement.Status status);

    /** Recent finished three-direction runs, newest first, for step-duration history. */
    List<Engagement> findTop20ByStatusAndSourceOrderByUpdatedAtDesc(Engagement.Status status, Engagement.Source source);
}
