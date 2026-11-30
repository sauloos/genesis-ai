package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Repository for {@link PrintOrderLine}. */
public interface PrintOrderLineRepository extends JpaRepository<PrintOrderLine, String> {

    List<PrintOrderLine> findByOrderId(String orderId);
    List<PrintOrderLine> findByResourceId(String resourceId);
    Optional<PrintOrderLine> findByPartnerIdAndPartnerRef(String partnerId, String partnerRef);
}
