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

    /**
     * The separate workspaces this client works in (for Genesis Brands, each brand they design),
     * the active one marked. {@link #listMine} and every other client screen show only the active
     * one. Optional: a tenant without workspaces returns none and the switcher never shows.
     */
    default List<Space> spaces(String clientUserId) {
        return List.of();
    }

    /**
     * One workspace: an id the provider recognises, its name, an optional status line, and when
     * it started ({@code since}, optional), which places work made before workspaces were tracked.
     */
    record Space(String id, String name, String detail, boolean active, java.time.Instant since) {
        public Space(String id, String name, String detail, boolean active) {
            this(id, name, detail, active, null);
        }
    }
}
