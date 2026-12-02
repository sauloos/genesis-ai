package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.service.CartService.CartItem;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/** Records what a client's paid cart granted. Recording is idempotent per (payment, key), so a
 *  repeated webhook or status poll cannot grant twice. Enforcement builds on this ledger. */
@Service
@RequiredArgsConstructor
public class ClientGrantService {

    private static final Logger log = LoggerFactory.getLogger(ClientGrantService.class);

    private final ClientGrantRepository repo;

    /** @return the grants newly recorded (empty when nothing in the cart grants, there is no
     *  client to attach them to, or they were already recorded). */
    public List<ClientGrant> record(String paymentId, String clientUserId, String engagementId, List<CartItem> cart) {
        if (paymentId == null || clientUserId == null || clientUserId.isBlank() || cart == null) {
            return List.of();
        }
        return cart.stream()
            .map(CartItem::grantKey)
            .filter(k -> k != null && !k.isBlank())
            .map(String::trim)
            .distinct()
            .filter(k -> !repo.existsByPaymentIdAndGrantKey(paymentId, k))
            .map(item -> {
                Instant now = Instant.now();
                ClientGrant g = new ClientGrant();
                g.setId(UUID.randomUUID().toString());
                g.setClientUserId(clientUserId);
                g.setPaymentId(paymentId);
                g.setGrantKey(item);
                g.setEngagementId(engagementId);
                g.setGrantedAt(now);
                // Recurring billing options carry an expiry so the grant lapses if not renewed.
                Integer expiryDays = cart.stream()
                    .filter(c -> item.equals(c.grantKey()) && c.grantExpiryDays() != null)
                    .map(CartService.CartItem::grantExpiryDays)
                    .findFirst().orElse(null);
                if (expiryDays != null) g.setExpiresAt(now.plus(expiryDays, ChronoUnit.DAYS));
                log.info("Client {} granted {} by payment {}{}", clientUserId, item, paymentId,
                    expiryDays != null ? " (expires in " + expiryDays + " days)" : "");
                return repo.save(g);
            })
            .toList();
    }

    public List<ClientGrant> forClient(String clientUserId) {
        return repo.findAllByClientUserIdOrderByGrantedAtDesc(clientUserId);
    }

    /** Removes the client's grants of this key (a plan they switched away from). Removed, not
     *  expired, because a subscription renewal extends every plan grant with an expiry. */
    public void revoke(String clientUserId, String key) {
        List<ClientGrant> rows = repo.findAllByClientUserIdOrderByGrantedAtDesc(clientUserId).stream()
            .filter(g -> key.equals(g.getGrantKey())).toList();
        repo.deleteAll(rows);
        rows.forEach(g -> log.info("Client {} grant {} ({}) revoked", clientUserId, g.getId(), key));
    }
}
