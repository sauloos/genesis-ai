package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/** Repository for {@link Basket}. Always looked up by client and brand together. */
public interface BasketRepository extends JpaRepository<Basket, String> {

    Optional<Basket> findByClientRefAndBrandRef(String clientRef, String brandRef);
}
