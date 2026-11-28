package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.service.CartService.CartItem;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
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
            .map(k -> {
                ClientGrant g = new ClientGrant();
                g.setId(UUID.randomUUID().toString());
                g.setClientUserId(clientUserId);
                g.setPaymentId(paymentId);
                g.setGrantKey(k);
                g.setEngagementId(engagementId);
                g.setGrantedAt(Instant.now());
                log.info("Client {} granted {} by payment {}", clientUserId, k, paymentId);
                return repo.save(g);
            })
            .toList();
    }

    public List<ClientGrant> forClient(String clientUserId) {
        return repo.findAllByClientUserIdOrderByGrantedAtDesc(clientUserId);
    }
}
