package ai.genesisbrands.fulfilment.kits;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Repository for {@link StarterKitApplication}. */
public interface StarterKitApplicationRepository extends JpaRepository<StarterKitApplication, String> {

    List<StarterKitApplication> findByClientRefAndKitId(String clientRef, String kitId);

    List<StarterKitApplication> findByStatusIn(List<String> statuses);

    void deleteByKitId(String kitId);

    /** A client's kit rows of one kind that delivered a file (the DIGITAL items' assets). */
    List<StarterKitApplication> findByClientRefAndKindAndAssetIdIsNotNull(String clientRef, String kind);
}
