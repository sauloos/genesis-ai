package ai.genesisbrands.standing;

import ai.genesisbrands.service.ClientDecision;
import ai.genesisbrands.service.ClientDecisionProvider;
import ai.genesisbrands.service.DecisionVerdict;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * Standing-agent inbox items in the client's shared decisions list. A thin wrapper over
 * {@link StandingService}: the same approve/reject, with the same feedback handling.
 * The full inbox item rides along as {@code payload} so a widget can render it as it does today.
 */
@Component
@ConditionalOnClass(ClientDecisionProvider.class)
public class StandingDecisionProvider implements ClientDecisionProvider {

    static final String PREFIX = "standing:";

    private final StandingService standing;
    private final ObjectMapper objectMapper;

    public StandingDecisionProvider(StandingService standing, ObjectMapper objectMapper) {
        this.standing = standing;
        this.objectMapper = objectMapper;
    }

    @Override
    public String kind() {
        return "standing";
    }

    @Override
    public List<ClientDecision> pending(String clientUserId) {
        return standing.inboxFor(clientUserId, InboxItem.PENDING, 100).stream().map(this::toDecision).toList();
    }

    @Override
    public int pendingCount(String clientUserId) {
        return (int) standing.pendingCount(clientUserId);
    }

    @Override
    public void decide(String clientUserId, String decisionId, DecisionVerdict verdict, String feedback) {
        if (decisionId == null || !decisionId.startsWith(PREFIX)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Decision not found");
        }
        standing.decide(clientUserId, decisionId.substring(PREFIX.length()), verdict == DecisionVerdict.APPROVE, feedback);
    }

    private ClientDecision toDecision(StandingService.InboxView v) {
        Map<String, Object> payload = objectMapper.convertValue(v, new TypeReference<Map<String, Object>>() {});
        return new ClientDecision(PREFIX + v.id(), kind(), v.title(), v.summary(), v.createdAt(),
            v.agentId(), v.agentName(), preview(v), ClientDecision.Actions.defaults(), null, payload);
    }

    private static ClientDecision.Preview preview(StandingService.InboxView v) {
        String text = v.summary() != null && !v.summary().isBlank() ? v.summary() : excerpt(v.body());
        if (v.attachments() != null) {
            for (StandingService.AttachmentView a : v.attachments()) {
                if (a.contentType() != null && a.contentType().startsWith("image/")) {
                    return ClientDecision.Preview.asset(a.url(), text);
                }
            }
        }
        return ClientDecision.Preview.text(text == null ? "" : text);
    }

    private static String excerpt(String body) {
        if (body == null) return null;
        return body.length() <= 300 ? body : body.substring(0, 300) + "…";
    }
}
