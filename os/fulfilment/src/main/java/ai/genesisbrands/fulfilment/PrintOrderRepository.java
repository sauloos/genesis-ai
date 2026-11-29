package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Repository for {@link PrintOrder}. Client-facing reads always filter by {@code clientRef}. */
public interface PrintOrderRepository extends JpaRepository<PrintOrder, String> {

    List<PrintOrder> findByClientRefOrderByCreatedAtDesc(String clientRef);
    Optional<PrintOrder> findByIdAndClientRef(String id, String clientRef);
    Optional<PrintOrder> findByIdempotencyKey(String idempotencyKey);
    /** Held orders whose cancel window has passed, for the submit job. */
    List<PrintOrder> findByStatusAndHoldUntilBefore(String status, Instant cutoff);
    /** Orders a partner is working on, for the status poll. */
    List<PrintOrder> findByStatusIn(java.util.Collection<String> statuses);
    List<PrintOrder> findByStatusOrderByCreatedAtDesc(String status);
    List<PrintOrder> findTop200ByOrderByCreatedAtDesc();

    /** What a connector key's live (not cancelled) orders add up to since {@code from}, for its monthly cap. */
    @Query("select coalesce(sum(o.total), 0) from PrintOrder o where o.connectorKeyId = :keyId "
        + "and o.status <> 'CANCELLED' and o.createdAt >= :from")
    java.math.BigDecimal spentByKeySince(@Param("keyId") String keyId, @Param("from") Instant from);

    /**
     * Claims an order for submission: only one replica wins, because the update matches only while
     * {@code submittedAt} is still null. Returns 1 when claimed.
     */
    @Transactional
    @Modifying
    @Query("update PrintOrder o set o.submittedAt = :now where o.id = :id and o.status = 'ORDERED' and o.submittedAt is null")
    int claimForSubmit(@Param("id") String id, @Param("now") Instant now);
}
