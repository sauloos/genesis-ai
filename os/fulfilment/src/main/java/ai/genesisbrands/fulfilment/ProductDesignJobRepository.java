package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Repository for {@link ProductDesignJob}; always filtered by the client. */
public interface ProductDesignJobRepository extends JpaRepository<ProductDesignJob, String> {

    Optional<ProductDesignJob> findByIdAndClientRef(String id, String clientRef);

    List<ProductDesignJob> findTop50ByClientRefOrderByCreatedAtDesc(String clientRef);

    long countByClientRefAndStatus(String clientRef, String status);

    boolean existsByClientRefAndProductIdAndStatus(String clientRef, String productId, String status);
}
