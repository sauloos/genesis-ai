package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Repository for {@link BasketQuote}. */
public interface BasketQuoteRepository extends JpaRepository<BasketQuote, String> {

    Optional<BasketQuote> findByIdAndBasketId(String id, String basketId);
}
