package ai.genesisbrands.controller;

import ai.genesisbrands.agent.brandbook.BrandBookTemplateRenderer;
import ai.genesisbrands.agent.logo.LogoOutput;
import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.AgentRegenerationJobRepository;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.EngagementDirectionVersionRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.AgentRegenerationService;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.BrandBookPreviewCache;
import ai.genesisbrands.service.DirectionEntitlements;
import ai.genesisbrands.service.EngagementOrchestratorService;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import ai.genesisbrands.service.PhotoSourcingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Server-enforced locks (nothing downloadable or full-size before payment) and the customer-safe error text. */
class EngagementLockEnforcementTest {

    private final EngagementRepository engagementRepo = mock(EngagementRepository.class);
    private final ClientGrantRepository grants = mock(ClientGrantRepository.class);
    private final AdminAuthHelper adminAuth = mock(AdminAuthHelper.class);
    private final AdminSessionService adminSession = mock(AdminSessionService.class);
    private final ClientAuthHelper clientAuthHelper = mock(ClientAuthHelper.class);
    private final HttpServletRequest req = mock(HttpServletRequest.class);
    private final ObjectMapper mapper = new ObjectMapper();

    private EngagementController controller;

    @BeforeEach
    void setUp() {
        controller = new EngagementController(engagementRepo, new DirectionEntitlements(grants, true),
            mock(EngagementOrchestratorService.class), mock(BrandBookTemplateRenderer.class), mock(BlobStorageService.class),
            mock(PhotoSourcingService.class), mapper, adminAuth, clientAuthHelper,
            mock(AgentRegenerationJobRepository.class), mock(AgentRegenerationService.class),
            mock(EngagementDirectionVersionRepository.class), new BrandBookPreviewCache(), adminSession);
        ClientUser owner = new ClientUser();
        owner.setId("c1");
        when(clientAuthHelper.resolve(req)).thenReturn(Optional.of(owner));
    }

    private static DirectionOutput direction(String name) {
        LogoOutput logo = new LogoOutput("e1", LogoOutput.Method.DALLE, "concept", "symbolism",
            "the prompt", "/api/assets/secret-full-size.png", "<svg/>", "why", 1);
        return new DirectionOutput(name, null, null, null, logo, null, null, "pdf/" + name + ".pdf", "zip/" + name + ".zip", null);
    }

    private Engagement engagement(Engagement.PaymentStatus pay, String chosen) throws Exception {
        Engagement e = new Engagement();
        e.setId("e1");
        e.setSource(Engagement.Source.CLIENT);
        e.setClientUserId("c1");
        e.setStatus(Engagement.Status.DONE);
        e.setPaymentStatus(pay);
        e.setChosenDirection(chosen);
        e.setResultsJson(mapper.writeValueAsString(new EngagementResults(
            List.of(direction("ANCHORED"), direction("EVOLVED"), direction("DISRUPTIVE")))));
        when(engagementRepo.findById("e1")).thenReturn(Optional.of(e));
        return e;
    }

    private void grant(String key) {
        ClientGrant g = new ClientGrant();
        g.setGrantKey(key);
        when(grants.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenReturn(List.of(g));
    }

    @Test
    void beforePaymentEveryDirectionIsAPreviewWithNoFullSizeImageOrFiles() throws Exception {
        engagement(Engagement.PaymentStatus.NONE, null);
        EngagementController.EngagementDetail detail = controller.get("e1", req);
        assertThat(detail.results().directions()).hasSize(3).allSatisfy(d -> {
            assertThat(d.pdfBlobPath()).isNull();
            assertThat(d.logoZipBlobPath()).isNull();
            assertThat(d.logo().imageUrl()).isNull();
            assertThat(d.logo().svgMarkup()).isNull();
            assertThat(d.logo().imagePrompt()).isNull();
            assertThat(d.logo().conceptDescription()).isEqualTo("concept");
        });
        assertThat(detail.downloadAllowed()).isFalse();
    }

    @Test
    void beforePaymentTheFilesAreRefused() throws Exception {
        engagement(Engagement.PaymentStatus.NONE, "EVOLVED");
        assertThat(controller.downloadPdf("e1", "EVOLVED", req).getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(controller.downloadLogoZip("e1", "EVOLVED", req).getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
    }

    @Test
    void essentialUnlocksOnlyTheChosenDirection() throws Exception {
        engagement(Engagement.PaymentStatus.PAID, "EVOLVED");
        grant("package.basic");
        EngagementController.EngagementDetail detail = controller.get("e1", req);
        for (DirectionOutput d : detail.results().directions()) {
            boolean chosen = d.direction().equals("EVOLVED");
            assertThat(d.pdfBlobPath() != null).as(d.direction()).isEqualTo(chosen);
            assertThat(d.logo().imageUrl() != null).as(d.direction()).isEqualTo(chosen);
        }
        assertThatThrownBy(() -> controller.downloadPdf("e1", "ANCHORED", req))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThatThrownBy(() -> controller.downloadLogoZip("e1", "DISRUPTIVE", req))
            .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void professionalUnlocksAllThree() throws Exception {
        engagement(Engagement.PaymentStatus.PAID, "EVOLVED");
        grant("package.medium");
        assertThat(controller.get("e1", req).results().directions())
            .allSatisfy(d -> assertThat(d.pdfBlobPath()).isNotNull());
    }

    @Test
    void aFailedRunShowsTheCustomerAMessageAndCodeNeverTheRawException() throws Exception {
        Engagement e = engagement(Engagement.PaymentStatus.NONE, null);
        e.setStatus(Engagement.Status.FAILED);
        e.setErrorMessage("java.lang.NullPointerException: Cannot invoke \"x\" at ai.genesisbrands.Foo.bar(Foo.java:12)");
        EngagementController.EngagementSummary summary = controller.get("e1", req).summary();
        assertThat(summary.errorMessage()).isEqualTo(EngagementController.EngagementSummary.SAFE_ERROR_MESSAGE)
            .doesNotContain("NullPointer").doesNotContain("genesisbrands");
        assertThat(summary.errorCode()).isEqualTo("ENGAGEMENT_FAILED");
    }

    @Test
    void theRawErrorStaysAvailableToAnAdmin() throws Exception {
        Engagement e = engagement(Engagement.PaymentStatus.NONE, null);
        e.setStatus(Engagement.Status.FAILED);
        e.setErrorMessage("raw detail");
        when(adminAuth.isAdminRequest(req)).thenReturn(true);
        assertThat(controller.get("e1", req).summary().errorMessage()).isEqualTo("raw detail");
    }

    @Test
    void aHealthyEngagementHasNoErrorFields() throws Exception {
        engagement(Engagement.PaymentStatus.NONE, null);
        EngagementController.EngagementSummary summary = controller.get("e1", req).summary();
        assertThat(summary.errorMessage()).isNull();
        assertThat(summary.errorCode()).isNull();
    }
}
