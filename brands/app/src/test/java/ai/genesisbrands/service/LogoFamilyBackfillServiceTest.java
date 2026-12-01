package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.agent.logo.LogoExportService;
import ai.genesisbrands.agent.logo.LogoFamily;
import ai.genesisbrands.agent.logo.LogoOutput;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LogoFamilyBackfillServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private EngagementRepository repo;
    private LogoExportService export;
    private LogoFamilyBackfillService service;

    @BeforeEach
    void setUp() {
        repo = mock(EngagementRepository.class);
        export = mock(LogoExportService.class);
        service = new LogoFamilyBackfillService(repo, export, mapper);
    }

    private DirectionOutput dir(String name, LogoFamily family) {
        var logo = new LogoOutput("e1", LogoOutput.Method.DALLE, "c", "s", "p", "/api/assets/x.png", null, "r", 1);
        var visual = new VisualIdentityOutput("e1",
            List.of(new VisualIdentityOutput.ColorSwatch("A", "#112233", "primary", null)), null, null, null, null, null, null, 1);
        return new DirectionOutput(name, new DirectionBrief("e1", null, null, null, null, null, null), null, visual,
            logo, null, null, "pdf", "old.zip", family);
    }

    private Engagement engagement(String chosen, DirectionOutput... dirs) throws Exception {
        Engagement e = new Engagement();
        e.setId("e1");
        e.setSource(Engagement.Source.CLIENT);
        e.setClientUserId("c1");
        e.setStatus(Engagement.Status.DONE);
        e.setPaymentStatus(Engagement.PaymentStatus.PAID);
        e.setChosenDirection(chosen);
        e.setResultsJson(mapper.writeValueAsString(new EngagementResults(List.of(dirs))));
        when(repo.findAllByStatusOrderByCreatedAtDesc(Engagement.Status.DONE)).thenReturn(List.of(e));
        when(repo.findById("e1")).thenReturn(Optional.of(e));
        return e;
    }

    @Test
    void dryRunListsChosenDirectionAndWritesNothing() throws Exception {
        engagement("EVOLVED", dir("ANCHORED", null), dir("EVOLVED", null));
        var r = service.run(true, null, false);
        assertEquals(1, r.wouldMake());
        assertEquals("EVOLVED", r.items().get(0).direction());
        verifyNoInteractions(export);
        verify(repo, never()).save(any());
    }

    @Test
    void skipsDirectionsThatAlreadyHaveAFamilyAndUnpaid() throws Exception {
        var fam = new LogoFamily("horizontal", List.of(new LogoFamily.Version("horizontal", Map.of("full", "/api/assets/a.png"))));
        Engagement e = engagement("EVOLVED", dir("EVOLVED", fam));
        assertEquals(0, service.run(true, null, false).wouldMake());
        e.setPaymentStatus(Engagement.PaymentStatus.NONE);
        assertEquals(0, service.run(true, null, false).engagementsScanned());
    }

    @Test
    void realRunWritesOnlyTheFamilyAndZipPath() throws Exception {
        Engagement e = engagement("EVOLVED", dir("ANCHORED", null), dir("EVOLVED", null));
        var fam = new LogoFamily("lockup", List.of(new LogoFamily.Version("horizontal", Map.of("full", "/api/assets/a.png"))));
        when(export.export(anyString(), anyString(), any(), anyString(), any(), anyString()))
            .thenReturn(new LogoExportService.Package("new.zip", fam));
        var r = service.run(false, null, false);
        assertEquals(1, r.made());
        assertEquals(0, r.failed());
        verify(repo).save(e);
        var out = mapper.readValue(e.getResultsJson(), EngagementResults.class).directions();
        assertNull(out.get(0).logoFamily());
        assertNotNull(out.get(1).logoFamily());
        assertEquals("new.zip", out.get(1).logoZipBlobPath());
        assertEquals("pdf", out.get(1).pdfBlobPath());
    }

    @Test
    void failedRenderIsReportedAndNotSaved() throws Exception {
        engagement("EVOLVED", dir("EVOLVED", null));
        when(export.export(anyString(), anyString(), any(), anyString(), any(), anyString()))
            .thenReturn(new LogoExportService.Package(null, null));
        var r = service.run(false, null, false);
        assertEquals(1, r.failed());
        verify(repo, never()).save(any());
    }
}
