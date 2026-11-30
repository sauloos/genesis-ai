package ai.genesisbrands.service;

import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.repository.AgentRegenerationJobRepository;
import ai.genesisbrands.repository.EngagementRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class RegenerationDecisionProviderTest {

    AgentRegenerationJobRepository jobs = mock(AgentRegenerationJobRepository.class);
    EngagementRepository engagements = mock(EngagementRepository.class);
    AgentRegenerationService service = mock(AgentRegenerationService.class);
    AgentCatalogService catalog = mock(AgentCatalogService.class);
    CoreAgent logo = mock(CoreAgent.class);
    RegenerationDecisionProvider provider;

    @BeforeEach
    void setUp() {
        when(logo.agentId()).thenReturn("logo");
        when(logo.displayName()).thenReturn("Logo");
        provider = new RegenerationDecisionProvider(jobs, engagements, service, catalog, List.of(logo), new ObjectMapper());
    }

    Engagement engagement(String id, String client) {
        Engagement e = new Engagement();
        e.setId(id);
        e.setClientUserId(client);
        return e;
    }

    AgentRegenerationJob job(String id, String agent) {
        AgentRegenerationJob j = new AgentRegenerationJob();
        j.setId(id);
        j.setEngagementId("e1");
        j.setDirection("EVOLVED");
        j.setAgentId(agent);
        j.setStatus(AgentRegenerationJob.Status.AWAITING_APPROVAL);
        j.setCompletedAt(Instant.parse("2026-11-01T10:00:00Z"));
        return j;
    }

    @Test
    void listsOnlyAwaitingDraftsOfAgentsOpenToClients() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c")).thenReturn(List.of(engagement("e1", "c")));
        when(jobs.findByEngagementIdInAndStatusOrderByCompletedAtDesc(anyCollection(), eq(AgentRegenerationJob.Status.AWAITING_APPROVAL)))
            .thenReturn(List.of(job("j1", "logo"), job("j2", "copy")));
        when(catalog.isAvailableForLiveView("logo")).thenReturn(true);
        when(catalog.isAvailableForLiveView("copy")).thenReturn(false);

        List<ClientDecision> out = provider.pending("c");
        assertEquals(1, out.size());
        assertEquals("regen:j1", out.get(0).id());
        assertEquals("Logo", out.get(0).agentName());
        assertEquals("j1", out.get(0).payload().get("jobId"));
        assertEquals("e1", out.get(0).payload().get("engagementId"));
        assertEquals(1, provider.pendingCount("c"));
    }

    @Test
    void noEngagementsMeansNoDecisions() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c")).thenReturn(List.of());
        assertTrue(provider.pending("c").isEmpty());
        verifyNoInteractions(jobs);
    }

    @Test
    void approveAndRejectReuseTheRegenerationService() {
        when(jobs.findById("j1")).thenReturn(Optional.of(job("j1", "logo")));
        when(engagements.findById("e1")).thenReturn(Optional.of(engagement("e1", "c")));

        provider.decide("c", "regen:j1", DecisionVerdict.APPROVE, null);
        verify(catalog).requireAvailableForLiveView("logo");
        verify(service).approve("j1", "c");

        provider.decide("c", "regen:j1", DecisionVerdict.REJECT, "meh");
        verify(service).reject("j1", "c", "meh");
    }

    @Test
    void anotherClientsDraftIsNotFound() {
        when(jobs.findById("j1")).thenReturn(Optional.of(job("j1", "logo")));
        when(engagements.findById("e1")).thenReturn(Optional.of(engagement("e1", "someone-else")));
        assertThrows(ResponseStatusException.class, () -> provider.decide("c", "regen:j1", DecisionVerdict.APPROVE, null));
        verify(service, never()).approve(any(), any());
    }

    @Test
    void gateBlocksWhenAgentIsOffForCustomers() {
        when(jobs.findById("j1")).thenReturn(Optional.of(job("j1", "logo")));
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND)).when(catalog).requireAvailableForLiveView("logo");
        assertThrows(ResponseStatusException.class, () -> provider.decide("c", "regen:j1", DecisionVerdict.APPROVE, null));
        verify(service, never()).approve(any(), any());
    }
}
