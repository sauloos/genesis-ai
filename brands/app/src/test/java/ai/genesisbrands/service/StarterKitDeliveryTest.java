package ai.genesisbrands.service;

import ai.genesisbrands.fulfilment.StarterKitTrigger;
import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.EngagementRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class StarterKitDeliveryTest {

    private final StarterKitTrigger trigger = mock(StarterKitTrigger.class);
    private final ObjectProvider<StarterKitTrigger> provider = mock(ObjectProvider.class);
    private final ClientGrantRepository grants = mock(ClientGrantRepository.class);
    private final EngagementRepository engagements = mock(EngagementRepository.class);
    private final StarterKitDelivery delivery = new StarterKitDelivery(provider, grants, engagements);

    StarterKitDeliveryTest() {
        when(provider.getIfAvailable()).thenReturn(trigger);
    }

    private static Engagement eng(Engagement.Status s, Engagement.PaymentStatus p) {
        Engagement e = new Engagement();
        e.setStatus(s);
        e.setPaymentStatus(p);
        e.setChosenDirection("EVOLVED");
        return e;
    }

    private static ClientGrant grant(String key, Instant expires) {
        ClientGrant g = new ClientGrant();
        g.setGrantKey(key);
        g.setExpiresAt(expires);
        return g;
    }

    @Test
    void firesOnlyWhenDonePaidAndAPackageIsHeld() {
        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(List.of(grant("package.medium", null), grant("package.basic", null)));
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1"))
            .thenReturn(List.of(eng(Engagement.Status.RUNNING, Engagement.PaymentStatus.PAID)));
        assertTrue(delivery.deliverForClient("c1").isEmpty());
        verify(trigger, never()).packageGranted(any(), any());

        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1"))
            .thenReturn(List.of(eng(Engagement.Status.DONE, Engagement.PaymentStatus.PAID)));
        assertEquals(Optional.of("package.medium"), delivery.deliverForClient("c1"));
        verify(trigger).packageGranted("c1", "package.medium"); // latest grant only
    }

    @Test
    void ignoresExpiredAndNonPackageGrantsAndMissingClient() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1"))
            .thenReturn(List.of(eng(Engagement.Status.DONE, Engagement.PaymentStatus.PAID)));
        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(List.of(
            grant("package.basic", Instant.now().minusSeconds(60)), grant("addon.rounds", null)));
        assertTrue(delivery.deliverForClient("c1").isEmpty());
        assertTrue(delivery.deliverForClient(null).isEmpty());
        verify(trigger, never()).packageGranted(any(), any());
    }

    @Test
    void repeatedCallsAreSafeAndATriggerFailureNeverEscapes() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1"))
            .thenReturn(List.of(eng(Engagement.Status.DONE, Engagement.PaymentStatus.PAID)));
        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(List.of(grant("package.basic", null)));
        org.mockito.Mockito.doThrow(new IllegalStateException("boom")).when(trigger).packageGranted(any(), any());
        assertTrue(delivery.deliverForClient("c1").isEmpty());
        assertTrue(delivery.deliverForClient("c1").isEmpty());
        verify(trigger, times(2)).packageGranted("c1", "package.basic"); // core dedupes per client/kit/item
    }

    @Test
    void waitsForAChosenDirectionThenFiresPackageAndPlanKits() {
        Engagement e = eng(Engagement.Status.DONE, Engagement.PaymentStatus.PAID);
        e.setChosenDirection(null);
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1")).thenReturn(List.of(e));
        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(List.of(
            grant("plan.pro", null), grant("package.basic", null), grant("plan.pro", null)));
        assertTrue(delivery.deliverForClient("c1").isEmpty());
        verify(trigger, never()).packageGranted(any(), any());

        e.setChosenDirection("ANCHORED");
        assertEquals(Optional.of("package.basic"), delivery.deliverForClient("c1"));
        verify(trigger).packageGranted("c1", "package.basic");
        verify(trigger).packageGranted("c1", "plan.pro"); // distinct
    }

    @Test
    void noTriggerBeanMeansNothingHappens() {
        when(provider.getIfAvailable()).thenReturn(null);
        assertTrue(delivery.deliverForClient("c1").isEmpty());
    }
}
