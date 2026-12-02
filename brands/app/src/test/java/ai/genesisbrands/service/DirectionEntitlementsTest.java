package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientGrantRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DirectionEntitlementsTest {

    private final ClientGrantRepository repo = mock(ClientGrantRepository.class);

    private DirectionEntitlements on() { return new DirectionEntitlements(repo, true); }

    private Engagement engagement(String chosen) {
        Engagement e = new Engagement();
        e.setId("eng1");
        e.setClientUserId("c1");
        e.setChosenDirection(chosen);
        e.setPaymentStatus(Engagement.PaymentStatus.PAID);
        return e;
    }

    private Engagement unpaid(String chosen) {
        Engagement e = engagement(chosen);
        e.setPaymentStatus(Engagement.PaymentStatus.NONE);
        return e;
    }

    private void grants(String... keys) {
        when(repo.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(
            java.util.Arrays.stream(keys).map(k -> {
                ClientGrant g = new ClientGrant();
                g.setGrantKey(k);
                return g;
            }).toList());
    }

    @Test
    void offMeansEveryDirectionIsOwned() {
        grants("package.basic");
        assertTrue(new DirectionEntitlements(repo, false).owns(engagement(null), "EVOLVED"));
    }

    @Test
    void noPackageGrantMeansAllDirections() {
        grants();
        assertTrue(on().owns(engagement(null), "DISRUPTIVE"));
    }

    @Test
    void mediumAndHighOwnAllThree() {
        grants("package.medium");
        assertTrue(on().owns(engagement("ANCHORED"), "DISRUPTIVE"));
        grants("package.basic", "package.high");
        assertTrue(on().owns(engagement("ANCHORED"), "EVOLVED"));
    }

    @Test
    void basicOwnsOnlyTheChosenDirection() {
        grants("package.basic");
        DirectionEntitlements ent = on();
        assertTrue(ent.owns(engagement("EVOLVED"), "evolved"));
        assertFalse(ent.owns(engagement("EVOLVED"), "ANCHORED"));
        assertFalse(ent.owns(engagement(null), "ANCHORED"), "nothing is owned until one is chosen");
        assertThrows(ResponseStatusException.class, () -> ent.requireOwns(engagement("EVOLVED"), "ANCHORED"));
    }

    @Test
    void basicMayChooseOnceButNotSwitch() {
        grants("package.basic");
        DirectionEntitlements ent = on();
        assertDoesNotThrow(() -> ent.requireMayChoose(engagement(null), "ANCHORED"));
        assertDoesNotThrow(() -> ent.requireMayChoose(engagement("ANCHORED"), "anchored"));
        assertThrows(ResponseStatusException.class, () -> ent.requireMayChoose(engagement("ANCHORED"), "EVOLVED"));
    }

    @Test
    void aGrantMadeForAnotherEngagementDoesNotApply() {
        ClientGrant g = new ClientGrant();
        g.setGrantKey("package.basic");
        g.setEngagementId("other");
        when(repo.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(List.of(g));
        assertTrue(on().owns(engagement(null), "EVOLVED"));
    }

    @Test
    void nothingIsOwnedBeforePayment() {
        grants("package.medium");
        DirectionEntitlements ent = on();
        assertEquals(DirectionEntitlements.Scope.LOCKED, ent.scopeOf(unpaid("EVOLVED")));
        assertFalse(ent.owns(unpaid("EVOLVED"), "EVOLVED"));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> ent.requireOwns(unpaid("EVOLVED"), "EVOLVED"));
        assertEquals(402, ex.getStatusCode().value());
    }

    @Test
    void lockedBeforePaymentEvenWhenEnforceIsOff() {
        grants();
        assertFalse(new DirectionEntitlements(repo, false).owns(unpaid(null), "EVOLVED"));
    }

    @Test
    void anEngagementWithNoClientIsAlwaysOwned() {
        Engagement e = new Engagement();
        e.setId("admin-run");
        assertTrue(on().owns(e, "ANCHORED"));
    }

    @Test
    void essentialUnlocksOnlyTheChosenOneAndProfessionalAll() {
        grants("package.basic");
        assertEquals(DirectionEntitlements.Scope.ONE, on().scopeOf(engagement("EVOLVED")));
        assertTrue(on().isOneDirectionPackage(engagement("EVOLVED")));
        grants("package.basic", "package.medium");
        assertEquals(DirectionEntitlements.Scope.ALL, on().scopeOf(engagement("EVOLVED")));
        assertFalse(on().isOneDirectionPackage(engagement("EVOLVED")));
    }

    @Test
    void professionalSwitchesTwiceThenIsRefused() {
        grants("package.medium");
        DirectionEntitlements ent = on();
        Engagement e = engagement("EVOLVED");
        assertEquals(2, ent.switchesLeft(e));
        ent.choose(e, "anchored");
        ent.choose(e, "DISRUPTIVE");
        assertEquals("DISRUPTIVE", e.getChosenDirection());
        assertEquals(0, ent.switchesLeft(e));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> ent.choose(e, "EVOLVED"));
        assertEquals(409, ex.getStatusCode().value());
        assertEquals("DISRUPTIVE", e.getChosenDirection());
    }

    @Test
    void undoRightAfterGivesTheSwitchBack() {
        grants("package.medium");
        DirectionEntitlements ent = on();
        Engagement e = engagement("EVOLVED");
        ent.choose(e, "ANCHORED");
        ent.choose(e, "EVOLVED"); // Undo
        assertEquals(2, ent.switchesLeft(e));
        assertEquals("EVOLVED", e.getChosenDirection());
    }

    @Test
    void anUndoAfterTheWindowCounts() {
        grants("package.medium");
        DirectionEntitlements ent = on();
        Engagement e = engagement("EVOLVED");
        ent.choose(e, "ANCHORED");
        e.setLastSwitchAt(java.time.Instant.now().minus(java.time.Duration.ofMinutes(10)));
        ent.choose(e, "EVOLVED");
        assertEquals(0, ent.switchesLeft(e));
    }

    @Test
    void picksBeforePaymentAndTheFirstChoiceAreFree() {
        grants("package.medium");
        DirectionEntitlements ent = on();
        Engagement e = unpaid("EVOLVED");
        ent.choose(e, "ANCHORED");
        ent.choose(e, "DISRUPTIVE");
        ent.choose(e, "EVOLVED");
        e.setPaymentStatus(Engagement.PaymentStatus.PAID);
        assertEquals(2, ent.switchesLeft(e));
        Engagement fresh = engagement(null);
        ent.choose(fresh, "ANCHORED");
        assertEquals(2, ent.switchesLeft(fresh));
    }

    @Test
    void premiumAndNoPackageHaveNoLimitAndEssentialNone() {
        grants("package.high", "package.medium");
        Engagement e = engagement("EVOLVED");
        assertNull(on().switchesLeft(e));
        for (String d : List.of("ANCHORED", "DISRUPTIVE", "EVOLVED", "ANCHORED")) on().choose(e, d);
        grants();
        assertNull(on().switchesLeft(engagement("EVOLVED")));
        grants("package.basic");
        assertEquals(0, on().switchesLeft(engagement("EVOLVED")));
        assertThrows(ResponseStatusException.class, () -> on().choose(engagement("EVOLVED"), "ANCHORED"));
    }
}
