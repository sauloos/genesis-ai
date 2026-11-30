package ai.genesisbrands.service;

import java.util.List;

/**
 * Extension point: a module that parks something for the signed-in client to approve or
 * reject. Every provider's decisions land in the one {@code /api/client/decisions} list.
 * Providers resolve everything from {@code clientUserId} (the session identity) and must
 * refuse any decision that does not belong to that client.
 */
public interface ClientDecisionProvider {

    /** Short stable key; every id this provider returns starts with {@code kind() + ":"}. */
    String kind();

    /** The client's pending decisions, newest first. */
    List<ClientDecision> pending(String clientUserId);

    int pendingCount(String clientUserId);

    /** Applies the verdict. {@code decisionId} is the full prefixed id. */
    void decide(String clientUserId, String decisionId, DecisionVerdict verdict, String feedback);
}
