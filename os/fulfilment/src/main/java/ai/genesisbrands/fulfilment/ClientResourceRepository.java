package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Repository for {@link ClientResource}. Client-facing reads always filter by {@code clientRef}. */
public interface ClientResourceRepository extends JpaRepository<ClientResource, String> {

    List<ClientResource> findByClientRefOrderByCreatedAtDesc(String clientRef);
    Optional<ClientResource> findByIdAndClientRef(String id, String clientRef);
    List<ClientResource> findByAssetIdIsNotNull();
}
