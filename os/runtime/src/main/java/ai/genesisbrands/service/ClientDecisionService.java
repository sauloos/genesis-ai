package ai.genesisbrands.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Merges every {@link ClientDecisionProvider} and routes a decision to the provider that owns its id. */
public class ClientDecisionService {

    private final List<ClientDecisionProvider> providers;

    public ClientDecisionService(List<ClientDecisionProvider> providers) {
        this.providers = providers == null ? List.of() : List.copyOf(providers);
    }

    public List<ClientDecision> pending(String clientUserId) {
        List<ClientDecision> all = new ArrayList<>();
        for (ClientDecisionProvider p : providers) all.addAll(p.pending(clientUserId));
        all.sort(Comparator.comparing((ClientDecision d) -> d.createdAt() == null ? Instant.EPOCH : d.createdAt()).reversed());
        return all;
    }

    public int pendingCount(String clientUserId) {
        int n = 0;
        for (ClientDecisionProvider p : providers) n += p.pendingCount(clientUserId);
        return n;
    }

    public void decide(String clientUserId, String decisionId, DecisionVerdict verdict, String feedback) {
        ClientDecisionProvider owner = providers.stream()
            .filter(p -> decisionId != null && decisionId.startsWith(p.kind() + ":"))
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Decision not found"));
        owner.decide(clientUserId, decisionId, verdict, feedback);
    }
}
