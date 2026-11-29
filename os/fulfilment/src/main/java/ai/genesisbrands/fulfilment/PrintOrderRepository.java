package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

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
}
