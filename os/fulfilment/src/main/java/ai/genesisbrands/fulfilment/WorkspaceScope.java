package ai.genesisbrands.fulfilment;

import ai.genesisbrands.service.ClientWorkspaceProvider;
import ai.genesisbrands.service.ClientWorkspaceProvider.Space;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Which of a client's workspaces (for Genesis Brands, their brands) an asset or resource belongs
 * to. New rows are tagged with the workspace that is active when they are made; the brand kit then
 * shows only the active workspace's rows. Everything goes through the core
 * {@link ClientWorkspaceProvider} SPI, so a tenant without workspaces tags nothing and sees
 * everything, as before.
 */
@Component
public class WorkspaceScope {

    private final ObjectProvider<ClientWorkspaceProvider> provider;

    public WorkspaceScope(ObjectProvider<ClientWorkspaceProvider> provider) {
        this.provider = provider;
    }

    /** The client's workspaces, or none when the tenant has none or the lookup fails. */
    public List<Space> spaces(String clientRef) {
        ClientWorkspaceProvider p = provider == null ? null : provider.getIfAvailable();
        if (p == null || clientRef == null) return List.of();
        try {
            List<Space> s = p.spaces(clientRef);
            return s == null ? List.of() : s;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** The id of the workspace the client has open, or null when there are none. */
    public String activeId(String clientRef) {
        return activeId(spaces(clientRef));
    }

    public static String activeId(List<Space> spaces) {
        return spaces.stream().filter(Space::active).map(Space::id).findFirst().orElse(null);
    }

    /**
     * The workspace an untagged row (made before rows were tagged) belongs to: the newest one
     * that already existed when the row was made, else the oldest. Stable, because a workspace
     * started later always has a later {@code since}.
     */
    public static String inferFor(Instant createdAt, List<Space> spaces) {
        if (spaces.isEmpty()) return null;
        Comparator<Space> bySince = Comparator.comparing(s -> s.since() == null ? Instant.EPOCH : s.since());
        if (createdAt != null) {
            Space best = spaces.stream()
                .filter(s -> s.since() == null || !s.since().isAfter(createdAt))
                .max(bySince).orElse(null);
            if (best != null) return best.id();
        }
        return spaces.stream().min(bySince).map(Space::id).orElse(null);
    }
}
