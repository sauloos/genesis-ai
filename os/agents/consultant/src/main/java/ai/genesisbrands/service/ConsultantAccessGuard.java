package ai.genesisbrands.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * SPI: decides whether a signed-in client may use the customer Consultant at all (chat, history,
 * suggestions, proposed actions, the connector). Core owns the call at every customer entry point;
 * the tenant decides the rule (for example "only after a purchase"). With no bean, every client is
 * allowed, so a bare platform deployment is unaffected.
 */
public interface ConsultantAccessGuard {

    ConsultantAccessGuard ALLOW_ALL = clientUserId -> true;

    /** True when this client may use the Consultant. */
    boolean allowed(String clientUserId);

    /** Throws 403 with a plain customer message when the client may not use the Consultant. */
    default void requireAccess(String clientUserId) {
        if (!allowed(clientUserId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Your Consultant is available once you have chosen a package.");
        }
    }
}
