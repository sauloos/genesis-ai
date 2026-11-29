package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Repository for {@link ShippingAddress}. Client-facing reads always filter by {@code clientRef}. */
public interface ShippingAddressRepository extends JpaRepository<ShippingAddress, String> {

    List<ShippingAddress> findByClientRefOrderByCreatedAtAsc(String clientRef);
    Optional<ShippingAddress> findByIdAndClientRef(String id, String clientRef);
}
