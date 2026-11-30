package ai.genesisbrands.service;

import ai.genesisbrands.controller.ClientDecisionController;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientDecisionServiceTest {

    static class Fake implements ClientDecisionProvider {
        final String kind; final List<ClientDecision> items; final List<String> decided = new ArrayList<>();
        Fake(String kind, List<ClientDecision> items) { this.kind = kind; this.items = items; }
        public String kind() { return kind; }
        public List<ClientDecision> pending(String c) { return items; }
        public int pendingCount(String c) { return items.size(); }
        public void decide(String c, String id, DecisionVerdict v, String f) { decided.add(c + "|" + id + "|" + v + "|" + f); }
    }

    static ClientDecision d(String id, String kind, long epoch) {
        return new ClientDecision(id, kind, "t", "s", Instant.ofEpochSecond(epoch), "a", "A",
            ClientDecision.Preview.text("x"), ClientDecision.Actions.defaults(), null, Map.of());
    }

    @Test
    void mergesNewestFirstAndSumsCounts() {
        ClientDecisionService svc = new ClientDecisionService(List.of(
            new Fake("regen", List.of(d("regen:1", "regen", 100), d("regen:2", "regen", 300))),
            new Fake("standing", List.of(d("standing:9", "standing", 200)))));
        assertEquals(List.of("regen:2", "standing:9", "regen:1"), svc.pending("c").stream().map(ClientDecision::id).toList());
        assertEquals(3, svc.pendingCount("c"));
    }

    @Test
    void routesByPrefixAndRejectsUnknown() {
        Fake regen = new Fake("regen", List.of());
        Fake standing = new Fake("standing", List.of());
        ClientDecisionService svc = new ClientDecisionService(List.of(regen, standing));
        svc.decide("c", "standing:5", DecisionVerdict.REJECT, "no");
        assertEquals(List.of("c|standing:5|REJECT|no"), standing.decided);
        assertTrue(regen.decided.isEmpty());
        assertThrows(ResponseStatusException.class, () -> svc.decide("c", "other:1", DecisionVerdict.APPROVE, null));
        assertThrows(ResponseStatusException.class, () -> svc.decide("c", null, DecisionVerdict.APPROVE, null));
    }

    @Test
    void controllerUsesSessionIdentityAndRequiresSignIn() {
        Fake regen = new Fake("regen", List.of(d("regen:1", "regen", 1)));
        ClientAuthHelper auth = mock(ClientAuthHelper.class);
        HttpServletRequest req = mock(HttpServletRequest.class);
        ClientUser user = new ClientUser();
        user.setId("client-1");
        ClientDecisionController ctl = new ClientDecisionController(new ClientDecisionService(List.of(regen)), auth);

        when(auth.resolve(req)).thenReturn(Optional.empty());
        assertEquals(401, assertThrows(ResponseStatusException.class, () -> ctl.list(req)).getStatusCode().value());

        when(auth.resolve(req)).thenReturn(Optional.of(user));
        assertEquals(1, ctl.list(req).size());
        assertEquals(Map.of("pending", 1), ctl.count(req));
        ctl.approve("regen:1", new ClientDecisionController.Decision("fine"), req);
        ctl.reject("regen:1", null, req);
        assertEquals(List.of("client-1|regen:1|APPROVE|fine", "client-1|regen:1|REJECT|null"), regen.decided);
    }
}
