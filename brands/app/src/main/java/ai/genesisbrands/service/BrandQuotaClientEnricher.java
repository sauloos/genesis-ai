package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.quota.QuotaClientEnricher;
import ai.genesisbrands.repository.ClientGrantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Supplies per-client tier and limit information for the quota admin view.
 * Bridges the core {@link QuotaClientEnricher} SPI with {@link AbilityEntitlements},
 * which knows about {@code ClientGrant}, {@code SubscriptionTier}, and honeymoon logic.
 */
@Service
@RequiredArgsConstructor
public class BrandQuotaClientEnricher implements QuotaClientEnricher {

    private final AbilityEntitlements entitlements;
    private final ClientGrantRepository grants;

    @Override
    public Optional<ClientTierInfo> tierInfoFor(String clientUserId) {
        // Most recent grant key (for display only — the tier resolution is in AbilityEntitlements)
        String grantKey = grants.findAllByClientUserIdOrderByGrantedAtDesc(clientUserId)
                .stream()
                .map(ClientGrant::getGrantKey)
                .findFirst()
                .orElse(null);

        return entitlements.effectiveTier(clientUserId).map(tier -> new ClientTierInfo(
                grantKey,
                tier.getTierKey(),
                tier.getConsultantRoundsPerWeek(),
                tier.getImprovementRunsPerMonth(),
                tier.getSocialAssetsPerMonth()
        ));
    }
}
