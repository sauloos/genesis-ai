package ai.genesisbrands.service;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

/**
 * Extension point: which product or option keys (the {@code grantKey} of a catalogue option) a
 * client already owns and that are still in force. Core serves them at {@code GET /api/client/grants}
 * for widgets such as productOptions, and the cart uses them to price upgrades; the tenant decides
 * where grants live. Core never reads a tenant model.
 */
public interface ClientGrantsProvider {

    /** Keys the client currently owns (expired grants excluded). Derived server-side per call. */
    Set<String> ownedKeys(String clientUserId);

    /** When the client first got this key (still in force), if known. Used to give a plan bought
     *  after a package the rest of that package's honeymoon as a free trial. */
    default Optional<Instant> grantedAt(String clientUserId, String key) {
        return Optional.empty();
    }

    /** Ends the client's grant of this key now, e.g. the plan they switched away from, so a later
     *  renewal cannot bring it back. Tenants that keep no grants may ignore it. */
    default void revoke(String clientUserId, String key) {
    }
}
