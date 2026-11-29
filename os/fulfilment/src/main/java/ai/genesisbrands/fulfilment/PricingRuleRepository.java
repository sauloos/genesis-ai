package ai.genesisbrands.fulfilment;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Repository for {@link PricingRule}. */
public interface PricingRuleRepository extends JpaRepository<PricingRule, String> {

    List<PricingRule> findByActiveTrue();
    Optional<PricingRule> findByScopeAndScopeKey(String scope, String scopeKey);
}
