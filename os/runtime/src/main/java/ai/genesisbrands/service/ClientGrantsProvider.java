package ai.genesisbrands.service;

import java.util.Set;

/**
 * Extension point: which product or option keys (the {@code grantKey} of a catalogue option) a
 * client already owns and that are still in force. Core serves them at {@code GET /api/client/grants}
 * for widgets such as productOptions; the tenant decides where grants live. Core never reads a
 * tenant model.
 */
public interface ClientGrantsProvider {

    /** Keys the client currently owns (expired grants excluded). Derived server-side per call. */
    Set<String> ownedKeys(String clientUserId);
}
