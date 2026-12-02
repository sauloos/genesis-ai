package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyOutput;
import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementDirectionVersionRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** The chooser's server side: who may choose, and the words/palette the decision cards show. */
class EngagementWorkspaceProviderTest {

    private final EngagementRepository repo = mock(EngagementRepository.class);
    private final EngagementDirectionVersionRepository versions = mock(EngagementDirectionVersionRepository.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final ai.genesisbrands.repository.ProductOptionRepository productOptions =
        mock(ai.genesisbrands.repository.ProductOptionRepository.class);
    private EngagementWorkspaceProvider provider;

    @BeforeEach
    void setUp() {
        provider = new EngagementWorkspaceProvider(repo, versions, mapper,
            new DirectionEntitlements(org.mockito.Mockito.mock(ai.genesisbrands.repository.ClientGrantRepository.class), false),
            productOptions, new SoleDirectionAutoChooser(repo, mapper),
            org.mockito.Mockito.mock(AgentRegenerationService.class), new ClientBrands(repo, null, mapper),
            new ProgressEstimator(repo, mapper));
        org.mockito.Mockito.when(repo.save(org.mockito.ArgumentMatchers.any(Engagement.class)))
            .thenAnswer(inv -> inv.getArgument(0));
        ReflectionTestUtils.setField(provider, "upgradeUrl", "/live/upgrade");
        ReflectionTestUtils.setField(provider, "anchoredDescriptor", "Builds on who you are today");
        ReflectionTestUtils.setField(provider, "evolvedDescriptor", "A confident step forward");
        ReflectionTestUtils.setField(provider, "disruptiveDescriptor", "The boldest move in your category");
        when(repo.save(any(Engagement.class))).thenAnswer(i -> i.getArgument(0));
    }

    private DirectionOutput direction(String name, DirectionBrief.PurposeDerivation purpose,
                                      VisualIdentityOutput visual, String tagline) {
        DirectionBrief brief = new DirectionBrief("e1",
            new DirectionBrief.BrandContext("One Way", null, null, null, null, List.of(), null),
            null, null, null, null, purpose);
        CopyOutput copy = tagline == null ? null : new CopyOutput("e1", tagline, null, null, null, null, null,
            List.of(), List.of(), null, 1);
        return new DirectionOutput(name, brief, copy, visual, null, null, null, name.toLowerCase() + ".pdf", null);
    }

    private Engagement engagement(Engagement.Status status, String owner, DirectionOutput... dirs) throws Exception {
        Engagement e = new Engagement();
        e.setId("e1");
        e.setStatus(status);
        e.setClientUserId(owner);
        e.setResultsJson(mapper.writeValueAsString(new EngagementResults(List.of(dirs))));
        when(repo.findById("e1")).thenReturn(Optional.of(e));
        return e;
    }

    @Test
    void chooseRecordsTheDirectionForTheOwnerOfAFinishedEngagement() throws Exception {
        Engagement e = engagement(Engagement.Status.DONE, "u1",
            direction("ANCHORED", null, null, null), direction("EVOLVED", null, null, null));

        ClientWorkItem item = provider.choose("e1", "evolved", "u1");

        assertThat(e.getChosenDirection()).isEqualTo("EVOLVED");
        verify(repo).save(e);
        assertThat(item.variants()).filteredOn(ClientWorkItem.Variant::chosen)
            .extracting(ClientWorkItem.Variant::key).containsExactly("EVOLVED");
    }

    @Test
    void anotherClientsEngagementLooksNonExistent() throws Exception {
        engagement(Engagement.Status.DONE, "u1", direction("ANCHORED", null, null, null));
        assertThatThrownBy(() -> provider.choose("e1", "ANCHORED", "intruder"))
            .isInstanceOf(NoSuchElementException.class);
        verify(repo, never()).save(any());
    }

    @Test
    void anUnknownDirectionIsRejected() throws Exception {
        engagement(Engagement.Status.DONE, "u1", direction("ANCHORED", null, null, null));
        assertThatThrownBy(() -> provider.choose("e1", "WILD", "u1"))
            .isInstanceOf(NoSuchElementException.class);
        verify(repo, never()).save(any());
    }

    @Test
    void anUnfinishedEngagementCannotBeChosenFrom() throws Exception {
        engagement(Engagement.Status.RUNNING, "u1", direction("ANCHORED", null, null, null));
        assertThatThrownBy(() -> provider.choose("e1", "ANCHORED", "u1"))
            .isInstanceOfSatisfying(ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(repo, never()).save(any());
    }

    @Test
    void listMineMarksOnlyTheNewestDeliveredEngagementCurrent() throws Exception {
        Engagement newest = engagement(Engagement.Status.DONE, "u1", direction("EVOLVED", null, null, null));
        newest.setId("new");
        Engagement older = engagement(Engagement.Status.DONE, "u1", direction("ANCHORED", null, null, null));
        older.setId("old");
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(newest, older));

        List<ClientWorkItem> items = provider.listMine("u1");

        assertThat(items).extracting(ClientWorkItem::current).containsExactly(true, false);
        assertThat(items.get(0).completedAt()).isNotNull();
    }

    @Test
    void listMineFillsTheDecisionForTheCurrentVariant() throws Exception {
        var purpose = new DirectionBrief.PurposeDerivation("  A calmer voice ", "t", "Sage", "r", "v",
            List.of("Your name", " ", "Your colours", "Your roots", "A fourth"),
            List.of("The old logo"), "a", "People over process", "May feel quiet", List.of(), List.of());
        var visual = new VisualIdentityOutput("e1", List.of(
            new VisualIdentityOutput.ColorSwatch("Ink", "#112233", "primary", "x"),
            new VisualIdentityOutput.ColorSwatch("Bad", "red", "accent", "x"),
            new VisualIdentityOutput.ColorSwatch("Short", "#123", "accent", "x"),
            new VisualIdentityOutput.ColorSwatch("Sand", "#AABBCC", "neutral", "x")),
            new VisualIdentityOutput.Typography("Fraunces", "Inter", "p"), null, null, null, null, null, 1);
        Engagement e = engagement(Engagement.Status.DONE, "u1", direction("EVOLVED", purpose, visual, " Here to stay "));
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));

        ClientWorkItem.Decision d = provider.listMine("u1").get(0).variants().get(0).decision();

        assertThat(d).isNotNull();
        assertThat(d.label()).isEqualTo("Evolved");
        assertThat(d.descriptor()).isEqualTo("A confident step forward");
        assertThat(d.tagline()).isEqualTo("Here to stay");
        assertThat(d.headlineFont()).isEqualTo("Fraunces");
        assertThat(d.summary()).isEqualTo("A calmer voice");
        assertThat(d.personality()).isEqualTo("Sage");
        assertThat(d.palette()).containsExactly("#112233", "#AABBCC");
        assertThat(d.keeps()).containsExactly("Your name", "Your colours", "Your roots"); // blank dropped, max 3
        assertThat(d.letsGo()).containsExactly("The old logo");
        assertThat(d.bet()).isEqualTo("People over process");
        assertThat(d.risk()).isEqualTo("May feel quiet");
        assertThat(d.previewUrl()).isEqualTo("/api/engagements/e1/preview/EVOLVED");
    }

    @Test
    void aDirectionWithoutABriefStillGetsALabelAndDescriptor() throws Exception {
        Engagement e = engagement(Engagement.Status.DONE, "u1", new DirectionOutput("ANCHORED", null, null, null,
            null, null, null, "a.pdf", null));
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));

        ClientWorkItem.Decision d = provider.listMine("u1").get(0).variants().get(0).decision();

        assertThat(d.label()).isEqualTo("Anchored");
        assertThat(d.descriptor()).isEqualTo("Builds on who you are today");
        assertThat(d.tagline()).isNull();
        assertThat(d.palette()).isEmpty();
        assertThat(d.keeps()).isEmpty();
    }

    // ---- progress, failure and offer fields ----

    private Engagement running(String playbook, String briefs, java.time.Instant updated) {
        Engagement e = new Engagement();
        e.setId("e1");
        e.setStatus(Engagement.Status.RUNNING);
        e.setPurposePlaybookJson(playbook);
        e.setBriefsJson(briefs);
        e.setUpdatedAt(updated);
        return e;
    }

    @Test
    void stageFollowsTheProgressRecordAndFallsBackToWhatIsSaved() {
        java.time.Instant now = java.time.Instant.parse("2026-11-30T12:00:00Z");
        assertThat(EngagementWorkspaceProvider.stageOf(running(null, null, now), mapper)).isEqualTo("Reading your answers");
        assertThat(EngagementWorkspaceProvider.stageOf(running("{}", null, now), mapper)).isEqualTo("Shaping your three directions");
        Engagement e = running("{}", "[]", now);
        EngagementProgress p = new EngagementProgress(now.toEpochMilli());
        p.begin("logo", "ANCHORED", "Logo", "Attempt 2 of 3", now.toEpochMilli());
        e.setProgressJson(p.toJson(mapper));
        assertThat(EngagementWorkspaceProvider.stageOf(e, mapper)).isEqualTo("Logo");
    }

    @Test
    void progressIsGroupedPerDirectionWithReadBack() {
        Engagement e = running("{}", "[]", java.time.Instant.now());
        EngagementProgress p = new EngagementProgress(1000L);
        p.expect("words", "ANCHORED", "Words");
        p.expect("words", "EVOLVED", "Words");
        p.expect("pdfs", null, "Putting your brand books together");
        e.setProgressJson(p.toJson(mapper));
        e.setReadBackJson("[\"You said you are a bakery.\"]");
        ClientWorkItem.Progress pr = EngagementProgressView.of(e, mapper, new ClientWorkItem.Estimate(10, 20));
        assertThat(pr.steps()).hasSize(1);
        assertThat(pr.groups()).extracting(ClientWorkItem.Group::variantKey).containsExactly("ANCHORED", "EVOLVED");
        assertThat(pr.groups().get(0).label()).isEqualTo("Anchored");
        assertThat(pr.readBack()).containsExactly("You said you are a bakery.");
    }

    @Test
    void handFinishedFailureHasItsOwnCustomerSafeMessage() {
        Engagement e = running(null, null, java.time.Instant.now());
        e.setHandFinishAt(java.time.Instant.now());
        assertThat(EngagementProgressView.failureMessage(e)).contains("by hand").doesNotContain("try again");
    }

    @Test
    void runningEngagementCarriesStageAndEstimate() {
        Engagement e = running(null, null, java.time.Instant.now());
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));
        List<ClientWorkItem> items = provider.listMine("u1");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).inProgress()).isTrue();
        assertThat(items.get(0).stage()).isEqualTo("Reading your answers");
        assertThat(items.get(0).estimate()).isNotNull();
        assertThat(items.get(0).failure()).isNull();
    }

    @Test
    void failedEngagementCarriesAFailureWithoutARetry() {
        Engagement e = running(null, null, java.time.Instant.now());
        e.setStatus(Engagement.Status.FAILED);
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));
        ClientWorkItem item = provider.listMine("u1").get(0);
        assertThat(item.inProgress()).isFalse();
        assertThat(item.failure()).isNotNull();
        assertThat(item.failure().retryable()).isFalse();
        assertThat(item.failure().retryUrl()).isNull();
        assertThat(item.failure().message()).contains("looking into it");
    }

    @Test
    void offerUsesTheActiveMediumPackagePrice() {
        ai.genesisbrands.model.ProductOption o = new ai.genesisbrands.model.ProductOption();
        o.setPriceCents(4900);
        o.setCurrency("usd");
        o.setActive(true);
        when(productOptions.findByGrantKey(DirectionEntitlements.MEDIUM)).thenReturn(List.of(o));
        ClientWorkItem.Offer offer = provider.offerFor("e 1", "EVOLVED");
        assertThat(offer.priceLabel()).isEqualTo("$49");
        assertThat(offer.priceCents()).isEqualTo(4900);
        assertThat(offer.url()).isEqualTo("/live/upgrade?item=e+1&direction=EVOLVED");
    }

    @Test
    void noActiveProductMeansNoOffer() {
        when(productOptions.findByGrantKey(DirectionEntitlements.MEDIUM)).thenReturn(List.of());
        assertThat(provider.offerFor("e1", "EVOLVED")).isNull();
    }

    @Test
    void priceLabelKeepsCentsOnlyWhenThereAreSome() {
        assertThat(EngagementWorkspaceProvider.priceLabel(4900, "usd")).isEqualTo("$49");
        assertThat(EngagementWorkspaceProvider.priceLabel(4950, "usd")).isEqualTo("$49.50");
    }

    // ---- slice 3: mission, suggestion and the look-inside preview ----

    private static final String PLAYBOOK_SECRET = "PLAYBOOK-ONLY-STRATEGY-TEXT";

    private DirectionOutput richDirection(String name) {
        CopyOutput copy = new CopyOutput("e1", "Here to stay", " To feed the street ", "story", "pitch",
            new CopyOutput.ToneGuide(List.of("Warm"), List.of(
                new CopyOutput.ToneExample("Warm", "Come in, the kettle is on", "Dear valued customer"),
                new CopyOutput.ToneExample("Warm", "We saved you a seat", "Your request is being processed"))),
            null, List.of(), List.of(), null, 1);
        var visual = new VisualIdentityOutput("e1", List.of(
            new VisualIdentityOutput.ColorSwatch("Ink", "#112233", "primary", "x"),
            new VisualIdentityOutput.ColorSwatch("Sand", "#AABBCC", "neutral", "x")),
            new VisualIdentityOutput.Typography("Fraunces", "Inter", "p"), null, null, null, null, null, 1);
        var playbook = new ai.genesisbrands.agent.playbook.PlaybookOutput("e1", PLAYBOOK_SECRET, PLAYBOOK_SECRET,
            PLAYBOOK_SECRET, PLAYBOOK_SECRET, PLAYBOOK_SECRET, List.of(PLAYBOOK_SECRET), PLAYBOOK_SECRET, 1);
        var family = new ai.genesisbrands.agent.logo.LogoFamily("horizontal", List.of(
            new ai.genesisbrands.agent.logo.LogoFamily.Version("horizontal", java.util.Map.of(
                "full", "/api/assets/full.png", "reversed", "/api/assets/rev.png"))));
        return new DirectionOutput(name, null, copy, visual, null, playbook, null, name.toLowerCase() + ".pdf", null, family);
    }

    @Test
    void lockedDirectionPreviewHasMissionRolesVoiceButNoFileUrlsAndNoPlaybookText() throws Exception {
        Engagement e = engagement(Engagement.Status.DONE, "u1", richDirection("EVOLVED"));
        e.setPaymentStatus(Engagement.PaymentStatus.NONE);
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));

        ClientWorkItem.Variant v = provider.listMine("u1").get(0).variants().get(0);

        assertThat(v.locked()).isTrue();
        assertThat(v.decision().mission()).isEqualTo("To feed the street");
        ClientWorkItem.Preview p = v.preview();
        assertThat(p.purpose()).isEqualTo("To feed the street");
        assertThat(p.colourRoles()).extracting(ClientWorkItem.ColourRole::role).containsExactly("Primary", "Neutral");
        assertThat(p.voiceSay()).containsExactly("Come in, the kettle is on", "We saved you a seat");
        assertThat(p.voiceNever()).containsExactly("Dear valued customer", "Your request is being processed");
        assertThat(p.logoVersions()).hasSize(1);
        assertThat(p.logoVersions().get(0).fullUrl()).isNull();
        assertThat(p.logoVersions().get(0).reversedUrl()).isNull();
        assertThat(p.applications()).extracting(ClientWorkItem.Application::kind).containsExactly("card", "banner", "signature");
        assertThat(v.assets()).isEmpty();
        assertThat(v.identity()).isNull();
        String json = mapper.findAndRegisterModules().writeValueAsString(v);
        assertThat(json).doesNotContain(PLAYBOOK_SECRET).doesNotContain("/api/assets/");
    }

    @Test
    void ownedDirectionPreviewLinksTheLogoFilesStillWithoutPlaybookText() throws Exception {
        Engagement e = engagement(Engagement.Status.DONE, "u1", richDirection("EVOLVED"));
        e.setPaymentStatus(Engagement.PaymentStatus.PAID);
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));

        ClientWorkItem.Variant v = provider.listMine("u1").get(0).variants().get(0);

        assertThat(v.locked()).isFalse();
        assertThat(v.preview().logoVersions().get(0).fullUrl()).isEqualTo("/api/assets/full.png");
        assertThat(v.preview().logoVersions().get(0).reversedUrl()).isEqualTo("/api/assets/rev.png");
        assertThat(mapper.findAndRegisterModules().writeValueAsString(v.preview())).doesNotContain(PLAYBOOK_SECRET);
    }

    @Test
    void theSuggestionIsTheConfiguredDirectionWithTheStoredReasonOnlyOnThatDirection() throws Exception {
        ReflectionTestUtils.setField(provider, "suggestedDirection", "evolved");
        Engagement e = engagement(Engagement.Status.DONE, "u1", richDirection("ANCHORED"), richDirection("EVOLVED"));
        e.setSuggestionReason(" You said GPs should recommend you. ");
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));

        List<ClientWorkItem.Variant> vs = provider.listMine("u1").get(0).variants();

        assertThat(vs.get(0).decision().suggested()).isFalse();
        assertThat(vs.get(0).decision().suggestionReason()).isNull();
        assertThat(vs.get(1).decision().suggested()).isTrue();
        assertThat(vs.get(1).decision().suggestionReason()).isEqualTo("You said GPs should recommend you.");
    }

    @Test
    void noStoredReasonMeansTheSuggestionHasNoReasonLine() throws Exception {
        ReflectionTestUtils.setField(provider, "suggestedDirection", "evolved");
        Engagement e = engagement(Engagement.Status.DONE, "u1", richDirection("EVOLVED"));
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));
        ClientWorkItem.Decision d = provider.listMine("u1").get(0).variants().get(0).decision();
        assertThat(d.suggested()).isTrue();
        assertThat(d.suggestionReason()).isNull();
    }

    @Test
    void aBlankSuggestedDirectionTurnsTheSuggestionOff() throws Exception {
        ReflectionTestUtils.setField(provider, "suggestedDirection", "");
        Engagement e = engagement(Engagement.Status.DONE, "u1", richDirection("EVOLVED"));
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u1")).thenReturn(List.of(e));
        assertThat(provider.listMine("u1").get(0).variants().get(0).decision().suggested()).isFalse();
    }
}
