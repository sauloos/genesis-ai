package ai.genesisbrands.service;

import java.util.List;
import java.util.Optional;

/**
 * Extension point behind the core {@code dashboardAssets}/{@code dashboardAgents} widgets.
 * Mirrors {@link ConsultantSubjectProvider}: the platform owns the mechanics (the widgets,
 * the REST endpoint, auth resolution), the tenant owns what a client's work items are and
 * how to look them up — for Genesis Brands today, a client's PAID/DONE Engagements and their
 * DirectionOutputs.
 */
public interface ClientWorkspaceProvider {

    List<ClientWorkItem> listMine(String clientUserId);

    Optional<ClientWorkItem.Variant> loadVersion(
        String workItemId, String variantKey, int versionNumber, String clientUserId);

    /**
     * Makes an archived version of one of the client's own variants current again; the version it
     * replaces must stay reachable as an archived one. Optional: a tenant that keeps no versions
     * leaves this, and the endpoint answers 404.
     */
    default void restoreVersion(String workItemId, String variantKey, int versionNumber, String clientUserId) {
        throw new UnsupportedOperationException("Restoring versions is not offered here");
    }
}
