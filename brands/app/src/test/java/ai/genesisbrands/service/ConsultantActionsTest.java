package ai.genesisbrands.service;

import ai.genesisbrands.model.ConsultantAction;
import ai.genesisbrands.repository.ConsultantActionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConsultantActionsTest {

    private final ConsultantActionRepository repo = mock(ConsultantActionRepository.class);
    private final List<Map<String, String>> performed = new ArrayList<>();
    private final ConsultantActionHandler handler = new ConsultantActionHandler() {
        public String type() { return "regenerate"; }
        public String perform(String client, Map<String, String> params) { performed.add(params); return "Started."; }
    };
    private final ConsultantActions actions = new ConsultantActions(repo, List.of(handler), new ObjectMapper());

    private ConsultantAction stored(String id, String client, Instant at, String blocked) {
        ConsultantAction a = new ConsultantAction();
        a.setId(id);
        a.setClientUserId(client);
        a.setType("regenerate");
        a.setStatus(ConsultantAction.PENDING);
        a.setParamsJson("{\"agentId\":\"logo\"}");
        a.setBlockedReason(blocked);
        a.setCreatedAt(at);
        when(repo.findById(id)).thenReturn(Optional.of(a));
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        return a;
    }

    @Test
    void confirmRunsTheHandlerOnceWithTheStoredParams() {
        stored("a1", "c1", Instant.now(), null);
        when(repo.transition(eq("a1"), eq("c1"), eq("PENDING"), eq("CONFIRMED"), any())).thenReturn(1, 0);
        var card = actions.confirm("c1", "a1");
        assertEquals("CONFIRMED", card.status());
        assertEquals("Started.", card.resultMessage());
        assertEquals(List.of(Map.of("agentId", "logo")), performed);
        assertThrows(ResponseStatusException.class, () -> actions.confirm("c1", "a1"));
        assertEquals(1, performed.size());
    }

    @Test
    void aHandlersNextStepAndPictureReachTheCardOnlyWhenTheyAreLocal() {
        ConsultantActionHandler withLink = new ConsultantActionHandler() {
            public String type() { return "regenerate"; }
            public String perform(String client, Map<String, String> params) { return "unused"; }
            @Override public Done complete(String client, Map<String, String> params) {
                return new Done("Made.", "/live/home?open=r1", "Review the draft", "https://evil.example/x.png");
            }
        };
        ConsultantActions withLinks = new ConsultantActions(repo, List.of(withLink), new ObjectMapper());
        stored("a1", "c1", Instant.now(), null);
        when(repo.transition(eq("a1"), eq("c1"), eq("PENDING"), eq("CONFIRMED"), any())).thenReturn(1);
        var card = withLinks.confirm("c1", "a1");
        assertEquals("Made.", card.resultMessage());
        assertEquals("/live/home?open=r1", card.resultUrl());
        assertEquals("Review the draft", card.resultLabel());
        assertNull(card.resultImageUrl());
        assertNull(ConsultantActions.local("//evil.example/x"));
        assertNull(ConsultantActions.local("/\\evil.example"));
    }

    @Test
    void anotherClientsActionIsNotFound() {
        stored("a1", "c1", Instant.now(), null);
        var e = assertThrows(ResponseStatusException.class, () -> actions.confirm("c2", "a1"));
        assertEquals(404, e.getStatusCode().value());
        assertTrue(performed.isEmpty());
    }

    @Test
    void blockedAndExpiredCardsCannotBeConfirmed() {
        stored("b", "c1", Instant.now(), "No runs left.");
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> actions.confirm("c1", "b")).getStatusCode().value());
        stored("old", "c1", Instant.now().minus(ConsultantActions.TTL).minusSeconds(5), null);
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> actions.confirm("c1", "old")).getStatusCode().value());
        assertTrue(performed.isEmpty());
    }

    @Test
    void proposingTwiceSupersedesTheOlderCard() {
        ConsultantAction old = stored("old", "c1", Instant.now(), null);
        when(repo.findByClientUserIdAndStatusOrderByCreatedAtAsc("c1", "PENDING")).thenReturn(List.of(old));
        actions.propose("c1", new ConsultantActions.Proposal("regenerate", "t", "d", "cost", null, null, null, Map.of("agentId", "logo")));
        verify(repo).transition(eq("old"), eq("c1"), eq("PENDING"), eq("EXPIRED"), any());
        assertThrows(IllegalArgumentException.class, () ->
            actions.propose("c1", new ConsultantActions.Proposal("unknown", "t", "d", null, null, null, null, Map.of())));
    }
}
