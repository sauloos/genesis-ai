package ai.genesisbrands.standing;

import ai.genesisbrands.platform.standing.StandingAgent;
import ai.genesisbrands.service.ClientNextStep;
import ai.genesisbrands.service.ClientNextStepProvider;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * "Let your agents work for you" on Home's "What's next": the first agent offered to the client
 * that they have not set up yet. Only offered agents count, so with every offer off it says nothing.
 */
@Component
public class StandingNextStep implements ClientNextStepProvider {

    static final int PRIORITY = 15;

    private final StandingCatalog catalog;
    private final StandingSubscriptionRepository subscriptions;

    public StandingNextStep(StandingCatalog catalog, StandingSubscriptionRepository subscriptions) {
        this.catalog = catalog;
        this.subscriptions = subscriptions;
    }

    @Override
    public List<ClientNextStep> nextSteps(String clientUserId) {
        Set<String> have = new HashSet<>();
        subscriptions.findByClientUserId(clientUserId).forEach(s -> have.add(s.getAgentId()));
        for (StandingAgent a : catalog.all()) {
            if (have.contains(a.agentId()) || !catalog.isOfferedTo(a.agentId(), clientUserId)) continue;
            return List.of(new ClientNextStep("standing-" + a.agentId(), "Let your " + catalog.displayName(a.agentId()) + " work for you",
                "It works on its own schedule, and nothing goes out until you approve it.", PRIORITY,
                "Set it up", "/live/team", "agent", null, null, null));
        }
        return List.of();
    }
}
