package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientGrantRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * Which of an engagement's three directions its client owns, decided server-side from the
 * purchase ledger ({@link ClientGrant}). Packages decide directions; subscriptions decide
 * abilities and are not handled here.
 *
 * <ul>
 *   <li>{@code package.medium} / {@code package.high}: all three directions.</li>
 *   <li>{@code package.basic}: the one direction the client chose, permanently.</li>
 *   <li>No package grant (an engagement paid before grants existed, or an unkeyed option):
 *       all three, so nobody who paid is locked out.</li>
 * </ul>
 *
 * Inert unless {@code genesis.entitlements.enforce=true}; while off, every direction is owned.
 * Grants made for a specific engagement apply to it; grants with no engagement apply to all of
 * the client's engagements.
 */
@Service
public class DirectionEntitlements {

    static final String BASIC = "package.basic";
    static final String MEDIUM = "package.medium";
    static final String HIGH = "package.high";

    private final ClientGrantRepository grants;
    private final boolean enforce;

    public DirectionEntitlements(ClientGrantRepository grants,
                                 @Value("${genesis.entitlements.enforce:false}") boolean enforce) {
        this.grants = grants;
        this.enforce = enforce;
    }

    /** True when the client owns this direction's deliverables (downloads, changes). */
    public boolean owns(Engagement e, String direction) {
        if (!enforce) return true;
        return switch (packageOf(e)) {
            case ALL -> true;
            case ONE -> e.getChosenDirection() != null && e.getChosenDirection().equalsIgnoreCase(direction);
        };
    }

    /** Throws 403 unless the client owns the direction. */
    public void requireOwns(Engagement e, String direction) {
        if (!owns(e, direction)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Your package does not include this direction. Upgrade to unlock it.");
        }
    }

    /** Throws 409 when a one-direction package has already chosen a different direction. */
    public void requireMayChoose(Engagement e, String direction) {
        if (!enforce || packageOf(e) == Scope.ALL) return;
        String chosen = e.getChosenDirection();
        if (chosen != null && !chosen.equalsIgnoreCase(direction)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Your package includes one direction and it is already chosen. Upgrade to switch.");
        }
    }

    private enum Scope { ALL, ONE }

    private Scope packageOf(Engagement e) {
        if (e.getClientUserId() == null) return Scope.ALL;
        List<String> keys = grants.findAllByClientUserIdOrderByGrantedAtDesc(e.getClientUserId()).stream()
            .filter(g -> g.getEngagementId() == null || g.getEngagementId().equals(e.getId()))
            .map(ClientGrant::getGrantKey)
            .toList();
        if (keys.contains(HIGH) || keys.contains(MEDIUM)) return Scope.ALL;
        if (keys.contains(BASIC)) return Scope.ONE;
        return Scope.ALL;
    }
}
