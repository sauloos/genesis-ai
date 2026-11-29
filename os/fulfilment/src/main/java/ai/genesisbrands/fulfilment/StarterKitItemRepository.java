package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Repository for {@link StarterKitItem}. */
public interface StarterKitItemRepository extends JpaRepository<StarterKitItem, String> {

    List<StarterKitItem> findByKitIdOrderBySortOrderAsc(String kitId);
}
