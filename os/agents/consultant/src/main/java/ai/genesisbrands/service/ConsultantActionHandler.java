package ai.genesisbrands.service;

import java.util.Map;

/**
 * Runs one type of action the customer Consultant proposed, once the client confirms it on the
 * chat's card ({@link ConsultantActions}). Core owns the proposal, the card and the single-use
 * confirm; the module that owns the capability (Genesis Brands' regeneration, fulfilment's
 * products) implements this. {@code clientUserId} comes from the session, and {@code params} are
 * what the handler's own tool stored when it proposed the action, never anything the browser sent.
 */
public interface ConsultantActionHandler {

    String type();

    /** Runs the action and returns what the card says afterwards. Throw to fail it with that message. */
    String perform(String clientUserId, Map<String, String> params);

    /**
     * What the card shows after a successful run: the message, and optionally a next step the
     * client can take ({@code url} + {@code label}) and a picture of the result ({@code imageUrl},
     * a same-origin URL the client may load). All but {@code message} may be null.
     */
    record Done(String message, String url, String label, String imageUrl) {
        public static Done of(String message) {
            return new Done(message, null, null, null);
        }
    }

    /** Runs the action; override instead of {@link #perform} to add a next step or a picture to the card. */
    default Done complete(String clientUserId, Map<String, String> params) {
        return Done.of(perform(clientUserId, params));
    }
}
