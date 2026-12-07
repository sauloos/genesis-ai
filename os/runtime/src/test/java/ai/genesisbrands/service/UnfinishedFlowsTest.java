package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowSession;
import ai.genesisbrands.model.Page;
import ai.genesisbrands.model.PageFlow;
import ai.genesisbrands.model.PageWidget;
import ai.genesisbrands.platform.FlowAnswerSource;
import ai.genesisbrands.repository.FlowSessionRepository;
import ai.genesisbrands.repository.PageFlowRepository;
import ai.genesisbrands.repository.PageRepository;
import ai.genesisbrands.repository.PageWidgetRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class UnfinishedFlowsTest {

    private final FlowSessionRepository sessions = mock(FlowSessionRepository.class);
    private final PageFlowRepository flows = mock(PageFlowRepository.class);
    private final PageRepository pages = mock(PageRepository.class);
    private final PageWidgetRepository widgets = mock(PageWidgetRepository.class);
    private UnfinishedFlows unfinished;

    /** A source that reports one answer per key in the context starting with "a". */
    private final FlowAnswerSource source = new FlowAnswerSource() {
        @Override public String widgetType() { return "questionnaire"; }
        @Override public FlowAnswers collect(PageWidget w, Map<String, Object> config, Map<String, Object> context) {
            List<ai.genesisbrands.model.QuestionnaireAnswer> answers = new ArrayList<>();
            context.keySet().stream().filter(k -> k.startsWith("a")).sorted().forEach(k -> {
                var a = new ai.genesisbrands.model.QuestionnaireAnswer();
                a.setQuestionId(k.equals("a1") ? "q-name" : "q-" + k);
                a.setValueJson(k.equals("a1") ? "\"  Flower Shop ABC \"" : "\"x\"");
                answers.add(a);
            });
            var name = new ai.genesisbrands.model.QuestionnaireQuestion();
            name.setId("q-name");
            name.setSignalKey("setup.businessName");
            return new FlowAnswers(List.of(name), answers);
        }
    };

    @BeforeEach
    void setUp() {
        unfinished = new UnfinishedFlows(sessions, flows, pages, widgets, List.of(source), new ObjectMapper(), "setup.businessName, other.name");
        PageFlow f = new PageFlow();
        f.setId("f1");
        f.setName("Get started");
        f.setSlug("get-started");
        f.setLive(true);
        when(flows.findById("f1")).thenReturn(Optional.of(f));
        Page p = new Page();
        p.setId("p4");
        p.setName("Your audience");
        when(pages.findById("p4")).thenReturn(Optional.of(p));
        PageWidget q = new PageWidget();
        q.setId("w1");
        q.setPageId("p4");
        q.setWidgetType("questionnaire");
        PageWidget other = new PageWidget();
        other.setId("w2");
        other.setPageId("p4");
        other.setWidgetType("accountMenu");
        when(widgets.findByPageIdOrderByOrderInSlotAsc("p4")).thenReturn(List.of(q, other));
    }

    private FlowSession session(String token, String context) {
        FlowSession s = new FlowSession();
        s.setToken(token);
        s.setPageFlowId("f1");
        s.setCurrentPageId("p4");
        s.setClientUserId("u1");
        s.setContextJson(context);
        s.setUpdatedAt(Instant.now());
        return s;
    }

    @Test
    void eachPartAnsweredSessionIsListed_namedByItsAnswer_withAResumeKeyAndNoToken() {
        when(sessions.findTop20ByClientUserIdAndEndedFalseAndSimulatedFalseAndExpiresAtAfterOrderByUpdatedAtDesc(eq("u1"), any()))
            .thenReturn(List.of(session("t2", "{\"a1\":1,\"a2\":2}"), session("t1", "{\"a2\":1}")));

        var list = unfinished.forClient("u1");

        assertThat(list).hasSize(2);
        var first = list.get(0);
        assertThat(first.name()).isEqualTo("Flower Shop ABC");
        assertThat(first.pageName()).isEqualTo("Your audience");
        assertThat(first.answered()).isEqualTo(2);
        assertThat(first.key()).isEqualTo(UnfinishedFlows.keyOf("t2")).doesNotContain("t2");
        assertThat(first.url()).isEqualTo("/live/get-started?resume=" + first.key());
        assertThat(list.get(1).name()).isNull();
        assertThat(unfinished.latestFor("u1", "f1")).map(FlowSession::getToken).contains("t2");
        assertThat(unfinished.byKey("u1", "f1", list.get(1).key())).map(FlowSession::getToken).contains("t1");
        assertThat(unfinished.byKey("u1", "f1", "nope")).isEmpty();
        assertThat(unfinished.byKey("u1", "other-flow", first.key())).isEmpty();
    }

    @Test
    void aSessionWithNoAnswersYet_isNotListed_andAnOlderOneIsListedButNotBroughtBackUnasked() {
        when(sessions.findTop20ByClientUserIdAndEndedFalseAndSimulatedFalseAndExpiresAtAfterOrderByUpdatedAtDesc(eq("u1"), any()))
            .thenReturn(List.of(session("fresh", "{}"), session("old", "{\"a1\":1}")));

        assertThat(unfinished.forClient("u1")).extracting(UnfinishedFlows.Unfinished::key)
            .containsExactly(UnfinishedFlows.keyOf("old"));
        assertThat(unfinished.latestFor("u1", "f1")).isEmpty();
    }

    @Test
    void aSessionIsAnsweringOnlyOnAPageThatAsksQuestions_answeredYetOrNot() {
        FlowSession past = session("past", "{\"a1\":1}");
        past.setCurrentPageId("p5");
        when(widgets.findByPageIdOrderByOrderInSlotAsc("p5")).thenReturn(List.of());
        when(sessions.findTop20ByClientUserIdAndEndedFalseAndSimulatedFalseAndExpiresAtAfterOrderByUpdatedAtDesc(eq("u1"), any()))
            .thenReturn(List.of(session("fresh", "{}"), past));

        assertThat(unfinished.answering("u1", UnfinishedFlows.keyOf("fresh"))).contains(true);
        assertThat(unfinished.answering("u1", UnfinishedFlows.keyOf("past"))).contains(false);
        assertThat(unfinished.answering("u1", "nope")).isEmpty();
        assertThat(unfinished.answering(null, UnfinishedFlows.keyOf("fresh"))).isEmpty();
    }

    @Test
    void noClient_noSessions() {
        assertThat(unfinished.forClient(null)).isEmpty();
        assertThat(unfinished.latestFor(null, "f1")).isEmpty();
    }
}
