package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Repository for {@link ClientAsset}. Client-facing reads always filter by {@code clientRef}. */
public interface ClientAssetRepository extends JpaRepository<ClientAsset, String> {

    List<ClientAsset> findByClientRefOrderByCreatedAtDesc(String clientRef);
    Optional<ClientAsset> findByIdAndClientRef(String id, String clientRef);
    List<ClientAsset> findByDerivedFrom(String derivedFrom);
    List<ClientAsset> findByTemplateIdIsNotNull();
}
