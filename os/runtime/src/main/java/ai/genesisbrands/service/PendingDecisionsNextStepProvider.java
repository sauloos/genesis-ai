package ai.genesisbrands.service;

import org.springframework.beans.factory.ObjectProvider;

import java.util.List;

/** "N decisions waiting", from the shared decisions list. Registered by ClientNextStepConfiguration. */
public class PendingDecisionsNextStepProvider implements ClientNextStepProvider {

    public static final int PRIORITY = 100;
    private final ObjectProvider<ClientDecisionService> decisions;

    public PendingDecisionsNextStepProvider(ObjectProvider<ClientDecisionService> decisions) {
        this.decisions = decisions;
    }

    @Override
    public List<ClientNextStep> nextSteps(String clientUserId) {
        ClientDecisionService svc = decisions.getIfAvailable();
        if (svc == null) return List.of();
        int n = svc.pendingCount(clientUserId);
        if (n <= 0) return List.of();
        String title = n == 1 ? "1 decision is waiting for you" : n + " decisions are waiting for you";
        return List.of(new ClientNextStep("decisions-waiting", title,
            "Look over what's ready and approve it or ask for changes.", PRIORITY,
            "Open your inbox", "/live/inbox", "decision"));
    }
}
