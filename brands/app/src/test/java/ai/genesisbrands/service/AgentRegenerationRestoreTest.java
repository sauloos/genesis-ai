package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.EngagementDirectionVersion;
import ai.genesisbrands.repository.EngagementDirectionVersionRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Making an earlier version current again: the replaced one is archived, nothing is re-run. */
class AgentRegenerationRestoreTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private EngagementRepository engagements;
    private EngagementDirectionVersionRepository versions;
    private DirectionEntitlements entitlements;
    private AgentRegenerationService service;
    private Engagement engagement;

    private static DirectionOutput dir(String key, String pdf) {
        return new DirectionOutput(key, null, null, null, null, null, null, pdf, null);
    }

    @BeforeEach
    void setUp() throws Exception {
        engagements = mock(EngagementRepository.class);
        versions = mock(EngagementDirectionVersionRepository.class);
        entitlements = mock(DirectionEntitlements.class);
        service = new AgentRegenerationService(null, entitlements, null, null, null, versions, engagements,
            null, null, null, null, null, null, null, null, null, mapper);

        engagement = new Engagement();
        engagement.setId("e1");
        engagement.setClientUserId("u1");
        engagement.setResultsJson(mapper.writeValueAsString(new EngagementResults(
            List.of(dir("ANCHORED", "a-v3.pdf"), dir("EVOLVED", "e-v3.pdf")))));
        when(engagements.findById("e1")).thenReturn(Optional.of(engagement));
        when(entitlements.owns(any(Engagement.class), any())).thenReturn(true);

        EngagementDirectionVersion v1 = new EngagementDirectionVersion();
        v1.setEngagementId("e1");
        v1.setDirection("EVOLVED");
        v1.setVersionNumber(1);
        v1.setDirectionOutputJson(mapper.writeValueAsString(dir("EVOLVED", "e-v1.pdf")));
        when(versions.findByEngagementIdAndDirectionAndVersionNumber("e1", "EVOLVED", 1)).thenReturn(Optional.of(v1));
        when(versions.countByEngagementIdAndDirection("e1", "EVOLVED")).thenReturn(2L);
    }

    @Test
    void restoringSwapsTheSnapshotInAndArchivesTheCurrentOne() throws Exception {
        service.restoreVersion("e1", "evolved", 1, "u1");

        ArgumentCaptor<EngagementDirectionVersion> archived = ArgumentCaptor.forClass(EngagementDirectionVersion.class);
        verify(versions).save(archived.capture());
        assertThat(archived.getValue().getVersionNumber()).isEqualTo(3);
        assertThat(archived.getValue().getDirectionOutputJson()).contains("e-v3.pdf");

        EngagementResults after = mapper.readValue(engagement.getResultsJson(), EngagementResults.class);
        assertThat(after.directions()).extracting(DirectionOutput::pdfBlobPath).containsExactly("a-v3.pdf", "e-v1.pdf");
    }

    @Test
    void anotherClientCannotRestore() {
        assertThatThrownBy(() -> service.restoreVersion("e1", "EVOLVED", 1, "someone-else"))
            .isInstanceOf(ResponseStatusException.class);
        verify(versions, never()).save(any());
    }

    @Test
    void aDirectionOutsideThePackageCannotBeRestored() {
        when(entitlements.owns(any(Engagement.class), any())).thenReturn(false);
        assertThatThrownBy(() -> service.restoreVersion("e1", "EVOLVED", 1, "u1"))
            .isInstanceOf(ResponseStatusException.class);
        verify(versions, never()).save(any());
    }
}
