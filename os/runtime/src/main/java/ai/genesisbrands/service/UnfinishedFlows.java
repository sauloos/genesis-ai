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
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A signed-in client's flows they started answering and left: a live session, linked to them,
 * whose current page holds an answer-capturing widget (one with a {@link FlowAnswerSource}) that
 * already has answers. Core never names a widget type: the sources say which widgets capture
 * answers, so a tenant's own questionnaire-like widget counts the moment it ships its source.
 * <p>
 * Used to offer "Continue" in the account menu and to put a client back in their session when
 * they open the flow on another device, where the browser has no saved session.
 */
@Service
public class UnfinishedFlows {

    /** How many recent sessions are looked at; a client rarely has more than a few live ones. */
    static final int SCAN = 20;

    /** One unfinished flow: where to continue, what the page is called and how far they got. */
    public record Unfinished(String flowId, String flowName, String pageName, String url,
                             int answered, int asked, Instant updatedAt) {}

    private final FlowSessionRepository sessions;
    private final PageFlowRepository flows;
    private final PageRepository pages;
    private final PageWidgetRepository widgets;
    private final Map<String, FlowAnswerSource> sources;
    private final ObjectMapper objectMapper;

    public UnfinishedFlows(FlowSessionRepository sessions, PageFlowRepository flows, PageRepository pages,
                           PageWidgetRepository widgets, List<FlowAnswerSource> sources, ObjectMapper objectMapper) {
        this.sessions = sessions;
        this.flows = flows;
        this.pages = pages;
        this.widgets = widgets;
        this.sources = sources.stream().collect(Collectors.toMap(FlowAnswerSource::widgetType, Function.identity(), (a, b) -> a));
        this.objectMapper = objectMapper;
    }

    /** The client's unfinished live flows, newest first, one per flow. */
    public List<Unfinished> forClient(String clientUserId) {
        if (clientUserId == null || clientUserId.isBlank() || sources.isEmpty()) return List.of();
        List<Unfinished> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (FlowSession s : recent(clientUserId)) {
            if (!seen.add(s.getPageFlowId())) continue;
            PageFlow flow = flows.findById(s.getPageFlowId()).filter(PageFlow::isLive).orElse(null);
            if (flow == null) continue;
            progress(s).ifPresent(p -> out.add(new Unfinished(flow.getId(), flow.getName(), p.pageName(),
                flow.getLivePath(), p.answered(), p.asked(), s.getUpdatedAt())));
        }
        return out;
    }

    /** The client's newest session on this flow that they left part-answered, if any. */
    public Optional<FlowSession> latestFor(String clientUserId, String pageFlowId) {
        if (clientUserId == null || clientUserId.isBlank() || sources.isEmpty()) return Optional.empty();
        for (FlowSession s : recent(clientUserId)) {
            if (!s.getPageFlowId().equals(pageFlowId)) continue;
            // Only the newest session on the flow decides: an older part-answered one the client
            // walked away from (by starting again) is not brought back.
            return progress(s).isPresent() ? Optional.of(s) : Optional.empty();
        }
        return Optional.empty();
    }

    private List<FlowSession> recent(String clientUserId) {
        return sessions.findTop20ByClientUserIdAndEndedFalseAndSimulatedFalseAndExpiresAtAfterOrderByUpdatedAtDesc(
            clientUserId, Instant.now());
    }

    private record Progress(String pageName, int answered, int asked) {}

    private Optional<Progress> progress(FlowSession s) {
        if (s.getCurrentPageId() == null) return Optional.empty();
        Map<String, Object> context = parse(s.getContextJson());
        if (context.isEmpty()) return Optional.empty();
        int answered = 0;
        int asked = 0;
        for (PageWidget w : widgets.findByPageIdOrderByOrderInSlotAsc(s.getCurrentPageId())) {
            FlowAnswerSource source = sources.get(w.getWidgetType());
            if (source == null) continue;
            try {
                FlowAnswerSource.FlowAnswers a = source.collect(w, parse(w.getConfigJson()), context);
                answered += a.answers().size();
                asked += a.questions().size();
            } catch (RuntimeException e) {
                // One widget's source failing never hides the rest or breaks the menu.
            }
        }
        if (answered == 0) return Optional.empty();
        String pageName = pages.findById(s.getCurrentPageId()).map(Page::getName).orElse(null);
        return Optional.of(new Progress(pageName, answered, asked));
    }

    private Map<String, Object> parse(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<String, Object> m = objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            return Map.of();
        }
    }
}
