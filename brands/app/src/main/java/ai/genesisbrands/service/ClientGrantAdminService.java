package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Admin-issued grants ("comps"): gives a client a plan or package without a payment. A comp is an
 * ordinary {@link ClientGrant} whose payment id is {@code admin-comp-...}, so entitlement code
 * treats it exactly like a paid one.
 */
@Service
@RequiredArgsConstructor
public class ClientGrantAdminService {

    private static final Logger log = LoggerFactory.getLogger(ClientGrantAdminService.class);
    static final String COMP_PREFIX = "admin-comp-";

    private final ClientGrantRepository grants;
    private final ClientUserRepository users;

    public record CompResult(ClientGrant grant, boolean created) {}

    /** Grants {@code grantKey} to the client without payment. Idempotent: an active grant of the
     *  same key (comp or paid) is returned unchanged. */
    public CompResult comp(String clientEmail, String clientUserId, String grantKey,
                           Integer expiresInDays, String note, String adminName) {
        if (grantKey == null || grantKey.isBlank() || !grantKey.contains(".")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "grantKey is required, e.g. plan.pro");
        }
        if (expiresInDays != null && expiresInDays <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expiresInDays must be positive");
        }
        ClientUser client = resolve(clientEmail, clientUserId);
        String key = grantKey.trim();
        Instant now = Instant.now();

        for (ClientGrant g : grants.findAllByClientUserIdOrderByGrantedAtDesc(client.getId())) {
            boolean active = g.getExpiresAt() == null || g.getExpiresAt().isAfter(now);
            if (key.equals(g.getGrantKey()) && active) {
                return new CompResult(g, false);
            }
        }

        ClientGrant g = new ClientGrant();
        g.setId(UUID.randomUUID().toString());
        g.setClientUserId(client.getId());
        // payment_id is varchar(36): the prefix plus 25 hex characters of a UUID.
        g.setPaymentId(COMP_PREFIX + UUID.randomUUID().toString().replace("-", "").substring(0, 25));
        g.setGrantKey(key);
        g.setGrantedAt(now);
        if (expiresInDays != null) g.setExpiresAt(now.plus(expiresInDays, ChronoUnit.DAYS));
        g = grants.save(g);
        log.info("ADMIN COMP: {} granted {} to client {} (grant {}, expires {}) note='{}'",
            adminName, key, client.getId(), g.getId(), g.getExpiresAt(), note == null ? "" : note);
        return new CompResult(g, true);
    }

    public void revoke(String grantId, String adminName) {
        ClientGrant g = grants.findById(grantId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Grant not found"));
        grants.delete(g);
        log.info("ADMIN REVOKE: {} revoked grant {} ({}) from client {}",
            adminName, g.getId(), g.getGrantKey(), g.getClientUserId());
    }

    public List<ClientGrant> list(String clientEmail, String clientUserId) {
        return grants.findAllByClientUserIdOrderByGrantedAtDesc(resolve(clientEmail, clientUserId).getId());
    }

    private ClientUser resolve(String email, String userId) {
        if (userId != null && !userId.isBlank()) {
            return users.findById(userId.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found"));
        }
        if (email != null && !email.isBlank()) {
            return users.findByEmail(email.trim().toLowerCase())
                .or(() -> users.findByEmail(email.trim()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Client not found"));
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "clientEmail or clientUserId is required");
    }
}
