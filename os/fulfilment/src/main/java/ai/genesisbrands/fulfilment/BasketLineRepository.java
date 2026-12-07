package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Repository for {@link BasketLine}. A line is always looked up within its basket. */
public interface BasketLineRepository extends JpaRepository<BasketLine, String> {

    List<BasketLine> findByBasketIdOrderByCreatedAtAsc(String basketId);
    Optional<BasketLine> findByIdAndBasketId(String id, String basketId);
}
