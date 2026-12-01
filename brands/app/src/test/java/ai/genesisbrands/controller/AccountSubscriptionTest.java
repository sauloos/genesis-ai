package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.SubscriptionTier;
import ai.genesisbrands.quota.QuotaProperties;
import ai.genesisbrands.quota.QuotaUsageService;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ProductOptionRepository;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import ai.genesisbrands.service.AbilityEntitlements;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AccountSubscriptionTest {

    private static ClientGrant grant(String key, String payment, Instant at, Instant exp) {
        ClientGrant g = new ClientGrant();
        g.setId(key + at);
        g.setClientUserId("c1");
        g.setPaymentId(payment);
        g.setGrantKey(key);
        g.setGrantedAt(at);
        g.setExpiresAt(exp);
        return g;
    }

    @Test
    void aCompedPlanShowsAsTheClientsPlan() {
        var sub = AccountController.currentSubscription(
            List.of(grant("plan.pro", "admin-comp-x", Instant.now(), null)), Instant.now());
        assertEquals("plan.pro", sub.packageKey());
        assertEquals("Professional", sub.packageLabel());
    }

    @Test
    void anActivePlanBeatsAPackageAndALapsedPlanFallsBack() {
        Instant now = Instant.now();
        var pkg = grant("package.basic", "p1", now.minus(5, ChronoUnit.DAYS), null);
        var lapsed = grant("plan.pro", "p2", now.minus(2, ChronoUnit.DAYS), now.minus(1, ChronoUnit.DAYS));
        assertEquals("package.basic", AccountController.currentSubscription(List.of(lapsed, pkg), now).packageKey());
        var active = grant("plan.growth", "p3", now.minus(1, ChronoUnit.DAYS), null);
        assertEquals("plan.growth", AccountController.currentSubscription(List.of(pkg, active), now).packageKey());
        assertEquals("Free", AccountController.currentSubscription(List.of(), now).packageLabel());
    }

    @Test
    void aCompedProGrantPassesTheAssetCheckLikeAPaidOne() {
        ClientGrantRepository grants = mock(ClientGrantRepository.class);
        SubscriptionTierRepository tiers = mock(SubscriptionTierRepository.class);
        QuotaUsageService usage = mock(QuotaUsageService.class);
        SubscriptionTier pro = new SubscriptionTier();
        pro.setTierKey("pro");
        pro.setSocialAssetsPerMonth(40);
        when(tiers.findById("pro")).thenReturn(Optional.of(pro));
        when(usage.remainingAssets(eq("c1"), anyInt())).thenReturn(40L);
        var ent = new AbilityEntitlements(grants, tiers, mock(ProductOptionRepository.class),
            usage, new QuotaProperties(), true);

        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(List.of());
        assertEquals(429, assertThrows(org.springframework.web.server.ResponseStatusException.class,
            () -> ent.requireAsset("c1")).getStatusCode().value());

        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(
            List.of(grant("plan.pro", "admin-comp-abc", Instant.now(), null)));
        assertDoesNotThrow(() -> ent.requireAsset("c1"));
        assertEquals("pro", ent.effectiveTier("c1").orElseThrow().getTierKey());
    }
}
