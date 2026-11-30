package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PrintCreditEntryRepository extends JpaRepository<PrintCreditEntry, String> {

    List<PrintCreditEntry> findByClientRef(String clientRef);

    List<PrintCreditEntry> findByOrderId(String orderId);

    boolean existsByClientRefAndSourceKey(String clientRef, String sourceKey);
}
