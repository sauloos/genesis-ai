package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.model.SubscriptionTier;
import ai.genesisbrands.quota.QuotaProperties;
import ai.genesisbrands.quota.QuotaUsageService;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ProductOptionRepository;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Which ability tier applies: the better of the package honeymoon and the plan while the
 *  honeymoon lasts, then the plan. */
class AbilityEntitlementsTierTest {

    private final ClientGrantRepository grants = mock(ClientGrantRepository.class);
    private final SubscriptionTierRepository tiers = mock(SubscriptionTierRepository.class);
    private final ProductOptionRepository options = mock(ProductOptionRepository.class);
    private final List<ClientGrant> owned = new ArrayList<>();
    private AbilityEntitlements entitlements;

    @BeforeEach
    void setUp() {
        entitlements = new AbilityEntitlements(grants, tiers, options, mock(QuotaUsageService.class),
            new QuotaProperties(), true);
        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c")).thenReturn(owned);
        for (String[] t : new String[][] {{"starter", "25"}, {"growth", "60"}, {"pro", "150"}}) {
            SubscriptionTier tier = new SubscriptionTier();
            tier.setTierKey(t[0]);
            tier.setConsultantRoundsPerWeek(Integer.parseInt(t[1]));
            when(tiers.findById(t[0])).thenReturn(Optional.of(tier));
        }
        ProductOption pro = new ProductOption();
        pro.setGrantKey("package.medium");
        pro.setHoneymoonTierKey("pro");
        pro.setHoneymoonDays(30);
        when(options.findByGrantKey("package.medium")).thenReturn(List.of(pro));
    }

    @Test
    void cheaperPlanDoesNotCutTheHoneymoonShort() {
        grant("plan.starter", 1, Instant.now().plus(Duration.ofDays(30)));
        grant("package.medium", 1, null);
        assertThat(entitlements.effectiveTier("c")).map(SubscriptionTier::getTierKey).contains("pro");
    }

    @Test
    void planAppliesAfterTheHoneymoon() {
        grant("plan.starter", 1, Instant.now().plus(Duration.ofDays(30)));
        grant("package.medium", 40, null);
        assertThat(entitlements.effectiveTier("c")).map(SubscriptionTier::getTierKey).contains("starter");
    }

    @Test
    void honeymoonAloneGivesItsTier() {
        grant("package.medium", 3, null);
        assertThat(entitlements.effectiveTier("c")).map(SubscriptionTier::getTierKey).contains("pro");
    }

    private void grant(String key, int daysAgo, Instant expires) {
        ClientGrant g = new ClientGrant();
        g.setClientUserId("c");
        g.setGrantKey(key);
        g.setGrantedAt(Instant.now().minus(Duration.ofDays(daysAgo)));
        g.setExpiresAt(expires);
        owned.add(g);
    }
}
