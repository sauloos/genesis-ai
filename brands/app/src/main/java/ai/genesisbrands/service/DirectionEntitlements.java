package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientGrantRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Which of an engagement's three directions its client owns, decided server-side from the
 * payment state and the purchase ledger ({@link ClientGrant}). Every engagement makes three
 * directions whatever the client later buys; what they bought decides what unlocks.
 *
 * <ul>
 *   <li><b>Not paid:</b> nothing is owned. The three directions are previews only (no downloads,
 *       no full-size images, no brand book pages). Always on, regardless of the enforce flag.</li>
 *   <li>{@code package.medium} / {@code package.high} (Professional): all three directions.</li>
 *   <li>{@code package.basic} (Essential): only the direction the client chose; the other two stay
 *       locked previews until they upgrade.</li>
 *   <li>Paid with no package grant (an engagement paid before grants existed, or an unkeyed
 *       option): all three, so nobody who paid is locked out.</li>
 * </ul>
 *
 * The Essential-versus-Professional narrowing is off only when {@code genesis.entitlements.enforce=false}
 * (then every paid direction is owned). An engagement with no client (an admin or Playground run)
 * is always owned. Grants made for a specific engagement apply to it; grants with no engagement
 * apply to all of the client's engagements.
 */
@Service
public class DirectionEntitlements {

    static final String BASIC = "package.basic";
    static final String MEDIUM = "package.medium";
    static final String HIGH = "package.high";

    /** Professional's switches of the main direction once paid. */
    static final int MEDIUM_SWITCHES = 2;
    /** Switching straight back within this time is an Undo, not a new switch. */
    static final Duration UNDO_WINDOW = Duration.ofMinutes(2);

    /** What a client owns of one engagement. */
    public enum Scope { LOCKED, ONE, ALL }

    private final ClientGrantRepository grants;
    private final boolean enforce;

    public DirectionEntitlements(ClientGrantRepository grants,
                                 @Value("${genesis.entitlements.enforce:true}") boolean enforce) {
        this.grants = grants;
        this.enforce = enforce;
    }

    /** True when the client owns this direction's deliverables (downloads, changes). */
    public boolean owns(Engagement e, String direction) {
        return switch (scopeOf(e)) {
            case ALL -> true;
            case LOCKED -> false;
            case ONE -> e.getChosenDirection() != null && e.getChosenDirection().equalsIgnoreCase(direction);
        };
    }

    /** True once the engagement's package is paid (or it has no client, so nothing to sell). */
    public boolean isPaid(Engagement e) {
        return e.getClientUserId() == null || e.getPaymentStatus() == Engagement.PaymentStatus.PAID;
    }

    /** Throws 402 before payment and 403 when the package leaves this direction locked. */
    public void requireOwns(Engagement e, String direction) {
        if (owns(e, direction)) return;
        if (!isPaid(e)) {
            throw new ResponseStatusException(HttpStatus.PAYMENT_REQUIRED,
                "Choose a package to unlock your brand files.");
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "Your package does not include this direction. Upgrade to unlock it.");
    }

    /** Throws 409 when a one-direction package has already chosen a different direction. */
    public void requireMayChoose(Engagement e, String direction) {
        if (scopeOf(e) != Scope.ONE) return;
        String chosen = e.getChosenDirection();
        if (chosen != null && !chosen.equalsIgnoreCase(direction)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Your package includes one direction and it is already chosen. Upgrade to switch.");
        }
    }

    /** True when the client holds the one-direction package for this engagement (and not the all-directions one). */
    public boolean isOneDirectionPackage(Engagement e) {
        return scopeOf(e) == Scope.ONE;
    }

    /**
     * How many more times the client may switch the main direction once paid: null when there is no
     * limit (Premium, no package grant, enforcement off, before payment), 0 for Essential.
     */
    public Integer switchesLeft(Engagement e) {
        Integer allowed = switchesAllowed(e);
        if (allowed == null) return null;
        int used = e.getDirectionSwitches() == null ? 0 : e.getDirectionSwitches();
        return Math.max(0, allowed - used);
    }

    private Integer switchesAllowed(Engagement e) {
        if (!isPaid(e) || !enforce || e.getClientUserId() == null) return null;
        List<String> keys = heldKeys(e);
        if (keys.contains(HIGH)) return null;
        if (keys.contains(MEDIUM)) return MEDIUM_SWITCHES;
        if (keys.contains(BASIC)) return 0;
        return null;
    }

    /**
     * Checks and records a choice of the main direction. Before payment a pick is a preference and is
     * never counted. Once paid, moving from one chosen direction to another is a switch: Essential has
     * none, Professional {@value #MEDIUM_SWITCHES}, Premium any number. Switching straight back within
     * {@link #UNDO_WINDOW} is an Undo and gives the switch back. Throws 409 when no switch is left.
     */
    public void choose(Engagement e, String direction) {
        String target = direction.toUpperCase();
        String chosen = e.getChosenDirection();
        boolean isSwitch = isPaid(e) && chosen != null && !chosen.equalsIgnoreCase(target);
        if (isSwitch) {
            Instant now = Instant.now();
            int used = e.getDirectionSwitches() == null ? 0 : e.getDirectionSwitches();
            boolean undo = target.equalsIgnoreCase(e.getLastSwitchFrom()) && e.getLastSwitchAt() != null
                && e.getLastSwitchAt().plus(UNDO_WINDOW).isAfter(now) && used > 0;
            if (undo) {
                e.setDirectionSwitches(used - 1);
                e.setLastSwitchFrom(null);
                e.setLastSwitchAt(null);
            } else {
                requireMayChoose(e, target);
                Integer left = switchesLeft(e);
                if (left != null && left <= 0) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "You have used the direction switches in your package. Upgrade to switch again.");
                }
                e.setDirectionSwitches(used + 1);
                e.setLastSwitchFrom(chosen.toUpperCase());
                e.setLastSwitchAt(now);
            }
        } else {
            requireMayChoose(e, target);
        }
        e.setChosenDirection(target);
    }

    public Scope scopeOf(Engagement e) {
        if (!isPaid(e)) return Scope.LOCKED;
        if (!enforce || e.getClientUserId() == null) return Scope.ALL;
        List<String> keys = heldKeys(e);
        if (keys.contains(HIGH) || keys.contains(MEDIUM)) return Scope.ALL;
        if (keys.contains(BASIC)) return Scope.ONE;
        return Scope.ALL;
    }

    private List<String> heldKeys(Engagement e) {
        return grants.findAllByClientUserIdOrderByGrantedAtDesc(e.getClientUserId()).stream()
            .filter(g -> g.getEngagementId() == null || g.getEngagementId().equals(e.getId()))
            .filter(g -> g.getExpiresAt() == null || g.getExpiresAt().isAfter(Instant.now()))
            .map(ClientGrant::getGrantKey)
            .toList();
    }
}
