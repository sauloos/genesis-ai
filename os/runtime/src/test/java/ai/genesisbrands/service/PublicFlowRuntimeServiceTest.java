package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowSession;
import ai.genesisbrands.model.Page;
import ai.genesisbrands.model.PageFlow;
import ai.genesisbrands.model.PageWidget;
import ai.genesisbrands.platform.WidgetOutcome;
import ai.genesisbrands.repository.PageFlowRepository;
import ai.genesisbrands.repository.PageRepository;
import ai.genesisbrands.repository.PageWidgetRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PublicFlowRuntimeServiceTest {

    @Mock private PageFlowRepository pageFlowRepo;
    @Mock private PageRepository pageRepo;
    @Mock private PageWidgetRepository pageWidgetRepo;
    @Mock private ai.genesisbrands.repository.FlowShellWidgetRepository shellRepo;
    @Mock private PageTransitionService pageTransitionService;
    @Mock private FlowSessionService flowSessionService;
    @Mock private UnfinishedFlows unfinishedFlows;

    private PublicFlowRuntimeService service;

    @BeforeEach
    void setUp() {
        service = new PublicFlowRuntimeService(pageFlowRepo, pageRepo, pageWidgetRepo, shellRepo,
            pageTransitionService, flowSessionService, new ObjectMapper(), unfinishedFlows);
    }

    private PageFlow flow(String id, String slug) {
        PageFlow f = new PageFlow();
        f.setId(id);
        f.setSlug(slug);
        return f;
    }

    private Page page(String id, String flowId) {
        Page p = new Page();
        p.setId(id);
        p.setPageFlowId(flowId);
        p.setName("Page " + id);
        p.setLayoutKey("SINGLE_COLUMN");
        return p;
    }

    private PageWidget widget(String pageId, String slotKey, int order, String widgetType, String configJson) {
        PageWidget w = new PageWidget();
        w.setId("w-" + pageId + "-" + slotKey + "-" + order);
        w.setPageId(pageId);
        w.setSlotKey(slotKey);
        w.setOrderInSlot(order);
        w.setWidgetType(widgetType);
        w.setConfigJson(configJson);
        return w;
    }

    private FlowSession session(String token, String flowId, String currentPageId, boolean ended) {
        FlowSession s = new FlowSession();
        s.setToken(token);
        s.setPageFlowId(flowId);
        s.setCurrentPageId(currentPageId);
        s.setEnded(ended);
        s.setExpiresAt(Instant.now().plusSeconds(3600));
        return s;
    }

    @Test
    void start_flowShellIsMergedAheadOfThePageWidgets_unlessThePageHidesIt() {
        PageFlow f = flow("f1", "shelled");
        when(pageFlowRepo.findLiveByRoute(null, "shelled")).thenReturn(Optional.of(f));
        when(flowSessionService.start("f1", false)).thenReturn(session("tok", "f1", "p1", false));
        Page p = page("p1", "f1");
        p.setLayoutKey("APP_SHELL");
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1")).thenReturn(List.of(
            widget("p1", "header", 0, "pageBadge", null), widget("p1", "main", 0, "content", null)));
        ai.genesisbrands.model.FlowShellWidget s = new ai.genesisbrands.model.FlowShellWidget();
        s.setId("shell-1");
        s.setPageFlowId("f1");
        s.setSlotKey("header");
        s.setWidgetType("appHeader");
        s.setConfigJson("{\"showAsk\":true}");
        when(shellRepo.findByPageFlowIdOrderByOrderInSlotAsc("f1")).thenReturn(List.of(s));
        when(pageTransitionService.outcomesForPage(p)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        var view = service.start("shelled", null, null);

        assertThat(view.page().widgets()).extracting(PublicFlowRuntimeService.PageWidgetView::widgetType)
            .containsExactly("appHeader", "pageBadge", "content");
        assertThat(view.page().widgets().get(0).config()).containsEntry("showAsk", true);

        p.setHideShell(true);
        var hidden = service.start("shelled", null, null);
        assertThat(hidden.page().widgets()).extracting(PublicFlowRuntimeService.PageWidgetView::widgetType)
            .containsExactly("pageBadge", "content");
    }

    @Test
    void start_signedInClientWithAnUnfinishedSession_isPutBackInIt_insteadOfStartingOver() {
        PageFlow f = flow("f1", "get-started");
        when(pageFlowRepo.findLiveByRoute(null, "get-started")).thenReturn(Optional.of(f));
        FlowSession left = session("old-tok", "f1", "p4", false);
        left.setClientUserId("u1");
        when(unfinishedFlows.latestFor("u1", "f1")).thenReturn(Optional.of(left));
        Page p = page("p4", "f1");
        when(pageRepo.findById("p4")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p4")).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(p)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        var view = service.start("get-started", null, "u1");

        assertThat(view.token()).isEqualTo("old-tok");
        assertThat(view.page().pageId()).isEqualTo("p4");
        org.mockito.Mockito.verify(flowSessionService, org.mockito.Mockito.never()).start("f1", false);
    }

    @Test
    void start_withAResumeKey_opensThatSession_andFresh_alwaysStartsANewOne() {
        PageFlow f = flow("f1", "get-started");
        when(pageFlowRepo.findLiveByRoute(null, "get-started")).thenReturn(Optional.of(f));
        FlowSession picked = session("picked-tok", "f1", "p4", false);
        when(unfinishedFlows.byKey("u1", "f1", "k1")).thenReturn(Optional.of(picked));
        FlowSession created = session("new-tok", "f1", "p1", false);
        when(flowSessionService.start("f1", false)).thenReturn(created);
        when(flowSessionService.get("new-tok")).thenReturn(created);
        when(pageRepo.findById(org.mockito.ArgumentMatchers.anyString()))
            .thenAnswer(i -> Optional.of(page(i.getArgument(0), "f1")));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc(org.mockito.ArgumentMatchers.anyString())).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(org.mockito.ArgumentMatchers.any())).thenReturn(List.of(WidgetOutcome.DEFAULT));

        assertThat(service.start("get-started", null, "u1", "k1", false).token()).isEqualTo("picked-tok");
        assertThat(service.start("get-started", null, "u1", "k1", true).token()).isEqualTo("new-tok");
        org.mockito.Mockito.verify(unfinishedFlows, org.mockito.Mockito.never()).latestFor("u1", "f1");
    }

    @Test
    void start_unknownOrInactiveSlug_throwsNoSuchElement() {
        when(pageFlowRepo.findLiveByRoute(null, "ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.start("ghost", null, null)).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void start_liveFlow_createsSessionAndReturnsRenderView() {
        PageFlow f = flow("f1", "verify-runtime");
        when(pageFlowRepo.findLiveByRoute(null, "verify-runtime")).thenReturn(Optional.of(f));
        FlowSession s = session("tok", "f1", "p1", false);
        when(flowSessionService.start("f1", false)).thenReturn(s);
        Page p = page("p1", "f1");
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1")).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(p))
            .thenReturn(List.of(WidgetOutcome.DEFAULT, new WidgetOutcome("error", "Error")));

        PublicFlowRuntimeService.PublicSessionView view = service.start("verify-runtime", null, null);

        assertThat(view.token()).isEqualTo("tok");
        assertThat(view.slug()).isEqualTo("verify-runtime");
        assertThat(view.livePath()).isEqualTo("/live/verify-runtime");
        assertThat(view.ended()).isFalse();
        assertThat(view.page().pageId()).isEqualTo("p1");
        assertThat(view.page().outcomes()).extracting(WidgetOutcome::key).containsExactly("next");
    }

    @Test
    void start_signedInVisitorOnAuthPage_rendersTheLinkedSessionNotTheStaleCopy() {
        PageFlow f = flow("f1", "dashboard");
        when(pageFlowRepo.findLiveByRoute(null, "dashboard")).thenReturn(Optional.of(f));
        // start() hands back the row as created; linking happens on a separate copy.
        when(flowSessionService.start("f1", false)).thenReturn(session("tok", "f1", "p1", false));
        FlowSession linked = session("tok", "f1", "p1", false);
        linked.setClientUserId("cu-1");
        when(flowSessionService.get("tok")).thenReturn(linked);
        Page p = page("p1", "f1");
        p.setRequiresAuth(true);
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1")).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(p)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        PublicFlowRuntimeService.PublicSessionView view = service.start("dashboard", null, "cu-1");

        verify(flowSessionService).linkClientUser("tok", "cu-1");
        assertThat(view.page().pageId()).isEqualTo("p1");
    }

    @Test
    void start_anonymousVisitorOnAuthPage_stillRequiresAuth() {
        PageFlow f = flow("f1", "dashboard");
        when(pageFlowRepo.findLiveByRoute(null, "dashboard")).thenReturn(Optional.of(f));
        when(flowSessionService.start("f1", false)).thenReturn(session("tok", "f1", "p1", false));
        Page p = page("p1", "f1");
        p.setRequiresAuth(true);
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));

        assertThatThrownBy(() -> service.start("dashboard", null, null))
            .isInstanceOf(AuthRequiredException.class);
    }

    @Test
    void startSimulated_resolvesByIdAndMarksSessionSimulated() {
        PageFlow f = flow("f1", "draft-flow");
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));
        FlowSession s = session("tok", "f1", "p1", false);
        s.setSimulated(true);
        when(flowSessionService.start("f1", true)).thenReturn(s);
        Page p = page("p1", "f1");
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1")).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(p)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        PublicFlowRuntimeService.PublicSessionView view = service.startSimulated("f1");

        assertThat(view.simulated()).isTrue();
        assertThat(view.token()).isEqualTo("tok");
    }

    @Test
    void startSimulated_authPage_rendersWithoutAClient() {
        PageFlow f = flow("f1", "home");
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));
        FlowSession s = session("tok", "f1", "p1", false);
        s.setSimulated(true);
        when(flowSessionService.start("f1", true)).thenReturn(s);
        Page p = page("p1", "f1");
        p.setRequiresAuth(true);
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1")).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(p)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        assertThat(service.startSimulated("f1").page()).isNotNull();
    }

    @Test
    void renderCurrentPage_contentWidget_returnsConfigAndOutcomes_excludingError() {
        PageFlow f = flow("f1", "s");
        FlowSession s = session("tok", "f1", "p1", false);
        when(flowSessionService.get("tok")).thenReturn(s);
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));
        Page p = page("p1", "f1");
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1"))
            .thenReturn(List.of(widget("p1", "main", 0, "content", "{\"heading\":\"Hi\",\"body\":\"Welcome\"}")));
        when(pageTransitionService.outcomesForPage(p))
            .thenReturn(List.of(WidgetOutcome.DEFAULT, new WidgetOutcome("error", "Error")));

        PublicFlowRuntimeService.PublicSessionView view = service.resume("tok", null);

        assertThat(view.page().widgets()).hasSize(1);
        assertThat(view.page().widgets().get(0).config()).containsEntry("heading", "Hi");
        assertThat(view.page().outcomes()).extracting(WidgetOutcome::key).containsExactly("next");
    }

    @Test
    void renderCurrentPage_redirectWidget_rendersLikeAnyOtherWidget() {
        PageFlow f = flow("f1", "s");
        FlowSession s = session("tok", "f1", "p1", false);
        when(flowSessionService.get("tok")).thenReturn(s);
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));
        Page p = page("p1", "f1");
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1")).thenReturn(List.of(
            widget("p1", "main", 0, "content", "{\"heading\":\"Hi\"}"),
            widget("p1", "main", 1, "redirect", "{\"targetUrl\":\"/discover\"}")
        ));
        when(pageTransitionService.outcomesForPage(p)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        PublicFlowRuntimeService.PublicSessionView view = service.resume("tok", null);

        assertThat(view.page().widgets()).extracting(PublicFlowRuntimeService.PageWidgetView::widgetType)
            .containsExactly("content", "redirect");
        assertThat(view.page().widgets().get(1).config()).containsEntry("targetUrl", "/discover");
    }

    @Test
    void renderCurrentPage_malformedConfigJson_fallsBackToEmptyMap_doesNotThrow() {
        PageFlow f = flow("f1", "s");
        FlowSession s = session("tok", "f1", "p1", false);
        when(flowSessionService.get("tok")).thenReturn(s);
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));
        Page p = page("p1", "f1");
        when(pageRepo.findById("p1")).thenReturn(Optional.of(p));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p1"))
            .thenReturn(List.of(widget("p1", "main", 0, "content", "not json")));
        when(pageTransitionService.outcomesForPage(p)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        PublicFlowRuntimeService.PublicSessionView view = service.resume("tok", null);

        assertThat(view.page().widgets().get(0).config()).isEmpty();
    }

    @Test
    void resume_endedSession_returnsEndedViewWithNullPage() {
        PageFlow f = flow("f1", "s");
        FlowSession s = session("tok", "f1", null, true);
        when(flowSessionService.get("tok")).thenReturn(s);
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));

        PublicFlowRuntimeService.PublicSessionView view = service.resume("tok", null);

        assertThat(view.ended()).isTrue();
        assertThat(view.page()).isNull();
    }

    @Test
    void advance_movesToNextPage_returnsUpdatedView() {
        FlowSession updated = session("tok", "f1", "p2", false);
        when(flowSessionService.advance("tok", "next"))
            .thenReturn(new FlowSessionService.AdvanceResult(updated, null, null));
        PageFlow f = flow("f1", "s");
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));
        Page p2 = page("p2", "f1");
        when(pageRepo.findById("p2")).thenReturn(Optional.of(p2));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p2")).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(p2)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        PublicFlowRuntimeService.PublicSessionView view = service.advance("tok", "next", null);

        assertThat(view.page().pageId()).isEqualTo("p2");
    }

    @Test
    void advance_redirectFlow_startsNewSessionOnTargetFlow_returnsItsSlug() {
        FlowSession ended = session("tok", "f1", null, true);
        when(flowSessionService.advance("tok", "next"))
            .thenReturn(new FlowSessionService.AdvanceResult(ended, "f2", null));
        FlowSession newSession = session("tok2", "f2", "p9", false);
        when(flowSessionService.start("f2", false)).thenReturn(newSession);
        PageFlow f2 = flow("f2", "target-flow");
        when(pageFlowRepo.findById("f2")).thenReturn(Optional.of(f2));
        Page p9 = page("p9", "f2");
        when(pageRepo.findById("p9")).thenReturn(Optional.of(p9));
        when(pageWidgetRepo.findByPageIdOrderByOrderInSlotAsc("p9")).thenReturn(List.of());
        when(pageTransitionService.outcomesForPage(p9)).thenReturn(List.of(WidgetOutcome.DEFAULT));

        PublicFlowRuntimeService.PublicSessionView view = service.advance("tok", "next", null);

        assertThat(view.token()).isEqualTo("tok2");
        assertThat(view.slug()).isEqualTo("target-flow");
    }

    @Test
    void advance_createEngagementEndAction_returnsNextUrlInView() {
        FlowSession ended = session("tok", "f1", null, true);
        when(flowSessionService.advance("tok", "next"))
            .thenReturn(new FlowSessionService.AdvanceResult(ended, null, "/your-results/eng-1"));
        PageFlow f = flow("f1", "s");
        when(pageFlowRepo.findById("f1")).thenReturn(Optional.of(f));

        PublicFlowRuntimeService.PublicSessionView view = service.advance("tok", "next", null);

        assertThat(view.ended()).isTrue();
        assertThat(view.page()).isNull();
        assertThat(view.nextUrl()).isEqualTo("/your-results/eng-1");
    }

    @Test
    void advance_alreadyEndedSession_propagatesIllegalState() {
        when(flowSessionService.advance("tok", "next"))
            .thenThrow(new IllegalStateException("FlowSession has already ended"));

        assertThatThrownBy(() -> service.advance("tok", "next", null)).isInstanceOf(IllegalStateException.class);
    }
}
