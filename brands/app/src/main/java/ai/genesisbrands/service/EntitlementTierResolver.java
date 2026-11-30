package ai.genesisbrands.service;

import ai.genesisbrands.fulfilment.pricing.ClientTierResolver;
import ai.genesisbrands.model.SubscriptionTier;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** The client's subscription tier for print pricing (a package's honeymoon counts as its tier). */
@Component
public class EntitlementTierResolver implements ClientTierResolver {

    private final AbilityEntitlements entitlements;

    public EntitlementTierResolver(AbilityEntitlements entitlements) {
        this.entitlements = entitlements;
    }

    @Override
    public Optional<String> tierKey(String clientRef) {
        return entitlements.effectiveTier(clientRef).map(SubscriptionTier::getTierKey)
            .filter(k -> !"grace".equals(k));
    }
}
