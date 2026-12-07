package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowSession;
import ai.genesisbrands.model.Page;
import ai.genesisbrands.model.PageFlow;
import ai.genesisbrands.model.PageWidget;
import ai.genesisbrands.model.QuestionnaireAnswer;
import ai.genesisbrands.model.QuestionnaireQuestion;
import ai.genesisbrands.platform.FlowAnswerSource;
import ai.genesisbrands.repository.FlowSessionRepository;
import ai.genesisbrands.repository.PageFlowRepository;
import ai.genesisbrands.repository.PageRepository;
import ai.genesisbrands.repository.PageWidgetRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * Each such session is listed on its own, named by the answer to the first question whose
 * signal key is in {@code genesis.flows.unfinished.name-signal-keys} (a tenant setting; Genesis
 * Brands names it by the business name). A session is addressed by a resume key, a one-way hash
 * of its token, so the token itself never leaves the session's own browser.
 */
@Service
public class UnfinishedFlows {

    /** How many recent sessions are looked at, and how many are listed. */
    static final int LISTED = 5;
    private static final int NAME_MAX = 60;

    /** One unfinished session: what to call it, where to continue and how far they got. */
    public record Unfinished(String key, String name, String flowName, String pageName, String url,
                             int answered, int asked, Instant updatedAt) {}

    private final FlowSessionRepository sessions;
    private final PageFlowRepository flows;
    private final PageRepository pages;
    private final PageWidgetRepository widgets;
    private final Map<String, FlowAnswerSource> sources;
    private final ObjectMapper objectMapper;
    private final Set<String> nameSignalKeys;

    public UnfinishedFlows(FlowSessionRepository sessions, PageFlowRepository flows, PageRepository pages,
                           PageWidgetRepository widgets, List<FlowAnswerSource> sources, ObjectMapper objectMapper,
                           @Value("${genesis.flows.unfinished.name-signal-keys:}") String nameSignalKeys) {
        this.sessions = sessions;
        this.flows = flows;
        this.pages = pages;
        this.widgets = widgets;
        this.sources = sources.stream().collect(Collectors.toMap(FlowAnswerSource::widgetType, Function.identity(), (a, b) -> a));
        this.objectMapper = objectMapper;
        this.nameSignalKeys = Arrays.stream(nameSignalKeys == null ? new String[0] : nameSignalKeys.split(","))
            .map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    /** The client's unfinished live sessions, newest first. */
    public List<Unfinished> forClient(String clientUserId) {
        if (clientUserId == null || clientUserId.isBlank() || sources.isEmpty()) return List.of();
        List<Unfinished> out = new ArrayList<>();
        for (FlowSession s : recent(clientUserId)) {
            if (out.size() >= LISTED) break;
            PageFlow flow = flows.findById(s.getPageFlowId()).filter(PageFlow::isLive).orElse(null);
            if (flow == null) continue;
            String key = keyOf(s.getToken());
            progress(s).ifPresent(p -> out.add(new Unfinished(key, p.name(), flow.getName(), p.pageName(),
                flow.getLivePath() + "?resume=" + key, p.answered(), p.asked(), s.getUpdatedAt())));
        }
        return out;
    }

    /** The client's newest session on this flow that they left part-answered, if any. */
    public Optional<FlowSession> latestFor(String clientUserId, String pageFlowId) {
        if (clientUserId == null || clientUserId.isBlank() || sources.isEmpty()) return Optional.empty();
        for (FlowSession s : recent(clientUserId)) {
            if (!s.getPageFlowId().equals(pageFlowId)) continue;
            // Only the newest session on the flow decides: an older part-answered one the client
            // walked away from (by starting again) is not brought back unasked.
            return progress(s).isPresent() ? Optional.of(s) : Optional.empty();
        }
        return Optional.empty();
    }

    /** The client's own live session on this flow with this resume key, if any. */
    public Optional<FlowSession> byKey(String clientUserId, String pageFlowId, String key) {
        if (clientUserId == null || clientUserId.isBlank() || key == null || key.isBlank()) return Optional.empty();
        return recent(clientUserId).stream()
            .filter(s -> s.getPageFlowId().equals(pageFlowId))
            .filter(s -> MessageDigest.isEqual(keyOf(s.getToken()).getBytes(StandardCharsets.UTF_8),
                key.trim().getBytes(StandardCharsets.UTF_8)))
            .findFirst();
    }

    /**
     * Whether the client's own session with this resume key is on a page that asks them questions
     * (it holds an answer-capturing widget), answered yet or not. Past that page (waiting for or
     * looking at what their answers made) the session is the brand being made, not a new brand.
     * Empty when no such session of theirs exists.
     */
    public Optional<Boolean> answering(String clientUserId, String key) {
        if (clientUserId == null || clientUserId.isBlank() || key == null || key.isBlank()) return Optional.empty();
        byte[] wanted = key.trim().getBytes(StandardCharsets.UTF_8);
        return recent(clientUserId).stream()
            .filter(s -> MessageDigest.isEqual(keyOf(s.getToken()).getBytes(StandardCharsets.UTF_8), wanted))
            .findFirst()
            .map(s -> s.getCurrentPageId() != null && widgets.findByPageIdOrderByOrderInSlotAsc(s.getCurrentPageId())
                .stream().anyMatch(w -> sources.containsKey(w.getWidgetType())));
    }

    static String keyOf(String token) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(Objects.toString(token, "").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(h, 0, 12);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<FlowSession> recent(String clientUserId) {
        return sessions.findTop20ByClientUserIdAndEndedFalseAndSimulatedFalseAndExpiresAtAfterOrderByUpdatedAtDesc(
            clientUserId, Instant.now());
    }

    private record Progress(String name, String pageName, int answered, int asked) {}

    private Optional<Progress> progress(FlowSession s) {
        if (s.getCurrentPageId() == null) return Optional.empty();
        Map<String, Object> context = parse(s.getContextJson());
        if (context.isEmpty()) return Optional.empty();
        int answered = 0;
        int asked = 0;
        String name = null;
        for (PageWidget w : widgets.findByPageIdOrderByOrderInSlotAsc(s.getCurrentPageId())) {
            FlowAnswerSource source = sources.get(w.getWidgetType());
            if (source == null) continue;
            try {
                FlowAnswerSource.FlowAnswers a = source.collect(w, parse(w.getConfigJson()), context);
                answered += a.answers().size();
                asked += a.questions().size();
                if (name == null) name = nameFrom(a);
            } catch (RuntimeException e) {
                // One widget's source failing never hides the rest or breaks the menu.
            }
        }
        if (answered == 0) return Optional.empty();
        String pageName = pages.findById(s.getCurrentPageId()).map(Page::getName).orElse(null);
        return Optional.of(new Progress(name, pageName, answered, asked));
    }

    /** The answer to the first naming question, as plain text. */
    private String nameFrom(FlowAnswerSource.FlowAnswers a) {
        if (nameSignalKeys.isEmpty() || a.questions() == null || a.answers() == null) return null;
        Map<String, String> signalByQuestion = a.questions().stream()
            .filter(q -> q.getId() != null && q.getSignalKey() != null && nameSignalKeys.contains(q.getSignalKey()))
            .collect(Collectors.toMap(QuestionnaireQuestion::getId, QuestionnaireQuestion::getSignalKey, (x, y) -> x));
        for (QuestionnaireAnswer ans : a.answers()) {
            if (ans.getQuestionId() == null || !signalByQuestion.containsKey(ans.getQuestionId())) continue;
            String text = textOf(ans.getValueJson());
            if (text != null) return text.length() > NAME_MAX ? text.substring(0, NAME_MAX).trim() + "…" : text;
        }
        return null;
    }

    private String textOf(String valueJson) {
        if (valueJson == null || valueJson.isBlank()) return null;
        try {
            JsonNode n = objectMapper.readTree(valueJson);
            if (n != null && n.isObject()) n = n.has("text") ? n.get("text") : n.get("value");
            String t = n != null && n.isValueNode() ? n.asText() : null;
            t = t == null ? null : t.replaceAll("\\s+", " ").trim();
            return t == null || t.isEmpty() ? null : t;
        } catch (Exception e) {
            String t = valueJson.trim();
            return t.isEmpty() ? null : t;
        }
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
