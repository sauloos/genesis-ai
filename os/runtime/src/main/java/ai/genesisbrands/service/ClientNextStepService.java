package ai.genesisbrands.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Merges every {@link ClientNextStepProvider}, highest priority first, capped at a limit. */
public class ClientNextStepService {

    public static final int DEFAULT_LIMIT = 3;
    public static final int MAX_LIMIT = 20;

    private final List<ClientNextStepProvider> providers;

    public ClientNextStepService(List<ClientNextStepProvider> providers) {
        this.providers = providers == null ? List.of() : List.copyOf(providers);
    }

    public List<ClientNextStep> nextSteps(String clientUserId, int limit) {
        int cap = Math.max(1, Math.min(limit, MAX_LIMIT));
        List<ClientNextStep> all = new ArrayList<>();
        for (ClientNextStepProvider p : providers) {
            try {
                List<ClientNextStep> steps = p.nextSteps(clientUserId);
                if (steps != null) all.addAll(steps);
            } catch (RuntimeException e) {
                // one broken provider must not hide the others
            }
        }
        all.sort(Comparator.comparingInt(ClientNextStep::priority).reversed());
        return all.size() > cap ? List.copyOf(all.subList(0, cap)) : List.copyOf(all);
    }
}
