package ai.genesisbrands.service;

import java.util.Map;

/**
 * Runs one type of action the customer Consultant proposed, once the client confirms it on the
 * chat's card ({@link ConsultantActions}). Core owns the proposal, the card and the single-use
 * confirm; the module that owns the capability (Genesis Brands' regeneration) implements this.
 * {@code clientUserId} comes from the session, and {@code params} are what the handler's own tool
 * stored when it proposed the action, never anything the browser sent.
 */
public interface ConsultantActionHandler {

    String type();

    /** Runs the action and returns what the card says afterwards. Throw to fail it with that message. */
    String perform(String clientUserId, Map<String, String> params);
}
