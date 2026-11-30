package ai.genesisbrands.service;

import ai.genesisbrands.controller.ClientNextStepController;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClientNextStepServiceTest {

    static ClientNextStep step(String id, int p) { return new ClientNextStep(id, id, "", p, null, null, "t"); }

    @Test
    void mergesSortsAndCaps() {
        ClientNextStepService s = new ClientNextStepService(List.of(
            c -> List.of(step("a", 1), step("b", 50)),
            c -> List.of(step("c", 10), step("d", 99))));
        assertEquals(List.of("d", "b", "c"), s.nextSteps("u", 3).stream().map(ClientNextStep::id).toList());
        assertEquals(1, s.nextSteps("u", 1).size());
    }

    @Test
    void zeroProvidersAndBrokenProviderAreFine() {
        assertTrue(new ClientNextStepService(List.of()).nextSteps("u", 3).isEmpty());
        ClientNextStepService s = new ClientNextStepService(List.of(
            c -> { throw new IllegalStateException("x"); }, c -> List.of(step("ok", 1))));
        assertEquals(1, s.nextSteps("u", 3).size());
    }

    @Test
    @SuppressWarnings("unchecked")
    void pendingDecisionsProvider() {
        ClientDecisionService svc = mock(ClientDecisionService.class);
        ObjectProvider<ClientDecisionService> op = mock(ObjectProvider.class);
        when(op.getIfAvailable()).thenReturn(svc);
        when(svc.pendingCount("u")).thenReturn(0, 2);
        PendingDecisionsNextStepProvider p = new PendingDecisionsNextStepProvider(op);
        assertTrue(p.nextSteps("u").isEmpty());
        List<ClientNextStep> out = p.nextSteps("u");
        assertEquals("2 decisions are waiting for you", out.get(0).title());
        assertEquals("/live/inbox", out.get(0).ctaUrl());
    }

    @Test
    void controllerRejectsSignedOut() {
        ClientAuthHelper auth = mock(ClientAuthHelper.class);
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(auth.resolve(req)).thenReturn(Optional.empty());
        ClientNextStepController c = new ClientNextStepController(new ClientNextStepService(List.of()), auth);
        ResponseStatusException e = assertThrows(ResponseStatusException.class, () -> c.list(3, req));
        assertEquals(401, e.getStatusCode().value());
    }

    @Test
    void controllerReturnsSteps() {
        ClientAuthHelper auth = mock(ClientAuthHelper.class);
        HttpServletRequest req = mock(HttpServletRequest.class);
        ClientUser u = mock(ClientUser.class);
        when(u.getId()).thenReturn("u1");
        when(auth.resolve(req)).thenReturn(Optional.of(u));
        ClientNextStepController c = new ClientNextStepController(
            new ClientNextStepService(List.of(x -> List.of(step("a", 1)))), auth);
        assertEquals(1, c.list(3, req).size());
    }
}
