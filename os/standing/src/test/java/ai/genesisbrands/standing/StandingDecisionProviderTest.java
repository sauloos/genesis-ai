package ai.genesisbrands.standing;

import ai.genesisbrands.service.ClientDecision;
import ai.genesisbrands.service.DecisionVerdict;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandingDecisionProviderTest {

    StandingService standing = mock(StandingService.class);
    StandingDecisionProvider provider = new StandingDecisionProvider(standing, new ObjectMapper().registerModule(new JavaTimeModule()));

    StandingService.InboxView view(String id, String contentType) {
        List<StandingService.AttachmentView> files = contentType == null ? List.of()
            : List.of(new StandingService.AttachmentView(0, "a", contentType, 1, "/f/" + id));
        return new StandingService.InboxView(id, "content", "Content", "DRAFT_POST", "Title", "Summary", "Body", null,
            "PENDING", null, Instant.parse("2026-11-01T10:00:00Z"), null, files);
    }

    @Test
    void wrapsPendingInboxItemsWithPrefixedIds() {
        when(standing.inboxFor("c", "PENDING", 100)).thenReturn(List.of(view("i1", "image/png"), view("i2", null)));
        List<ClientDecision> out = provider.pending("c");
        assertEquals("standing:i1", out.get(0).id());
        assertEquals("asset", out.get(0).preview().type());
        assertEquals("/f/i1", out.get(0).preview().imageUrl());
        assertEquals("text", out.get(1).preview().type());
        assertEquals("i2", out.get(1).payload().get("id"));
        assertEquals("Content", out.get(1).agentName());
    }

    @Test
    void countAndDecisionDelegateToTheStandingService() {
        when(standing.pendingCount("c")).thenReturn(4L);
        assertEquals(4, provider.pendingCount("c"));
        provider.decide("c", "standing:i1", DecisionVerdict.APPROVE, "nice");
        verify(standing).decide("c", "i1", true, "nice");
        provider.decide("c", "standing:i2", DecisionVerdict.REJECT, null);
        verify(standing).decide("c", "i2", false, null);
        assertThrows(ResponseStatusException.class, () -> provider.decide("c", "regen:x", DecisionVerdict.APPROVE, null));
    }
}
