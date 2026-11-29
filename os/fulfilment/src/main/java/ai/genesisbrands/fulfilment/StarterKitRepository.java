package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Repository for {@link StarterKit}. */
public interface StarterKitRepository extends JpaRepository<StarterKit, String> {

    List<StarterKit> findByActiveTrue();
}
