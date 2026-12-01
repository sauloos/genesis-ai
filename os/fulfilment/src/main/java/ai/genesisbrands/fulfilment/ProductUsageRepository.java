package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ProductUsageRepository extends JpaRepository<ProductUsage, String> {
    List<ProductUsage> findByClientRef(String clientRef);
    List<ProductUsage> findByResourceId(String resourceId);
    List<ProductUsage> findByClientRefAndKitItem(String clientRef, String kitItem);
}
