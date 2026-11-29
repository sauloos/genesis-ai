package ai.genesisbrands.service;

import ai.genesisbrands.fulfilment.StarterKitTrigger;
import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.EngagementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;

/**
 * Fires the core {@link StarterKitTrigger} when a client's package is delivered: the client holds
 * a package grant (a paid cart item whose key starts with {@code package.}) AND has an engagement
 * that is DONE and PAID. Those two facts become true in either order, so this is called from both
 * places: the end of the orchestrator run (DONE) and payment success (grant recorded, PAID).
 * <p>
 * Safe to call any number of times: the core kit service is idempotent per client, kit and item,
 * and the trigger runs asynchronously. Nothing here throws, so delivery is never broken by it.
 * Only the client's most recent, unexpired package grant fires, so an upgrade does not also
 * re-apply the smaller kit.
 */
@Service
public class StarterKitDelivery {

    private static final Logger log = LoggerFactory.getLogger(StarterKitDelivery.class);
    static final String PACKAGE_PREFIX = "package.";

    private final ObjectProvider<StarterKitTrigger> trigger;
    private final ClientGrantRepository grants;
    private final EngagementRepository engagements;

    public StarterKitDelivery(ObjectProvider<StarterKitTrigger> trigger, ClientGrantRepository grants,
                              EngagementRepository engagements) {
        this.trigger = trigger;
        this.grants = grants;
        this.engagements = engagements;
    }

    /** @return the package code the trigger was fired for, or empty when not (yet) deliverable. */
    public Optional<String> deliverForClient(String clientUserId) {
        try {
            if (clientUserId == null || clientUserId.isBlank()) return Optional.empty();
            StarterKitTrigger t = trigger.getIfAvailable();
            if (t == null) return Optional.empty();
            boolean delivered = engagements.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId).stream()
                .anyMatch(e -> e.getStatus() == Engagement.Status.DONE
                    && e.getPaymentStatus() == Engagement.PaymentStatus.PAID);
            if (!delivered) return Optional.empty();
            Instant now = Instant.now();
            Optional<String> pkg = grants.findAllByClientUserIdOrderByGrantedAtDesc(clientUserId).stream()
                .filter(g -> g.getGrantKey() != null && g.getGrantKey().startsWith(PACKAGE_PREFIX))
                .filter(g -> g.getExpiresAt() == null || g.getExpiresAt().isAfter(now))
                .map(ClientGrant::getGrantKey)
                .findFirst();
            pkg.ifPresent(code -> {
                log.info("Firing starter kit trigger for package {}", code);
                t.packageGranted(clientUserId, code);
            });
            return pkg;
        } catch (RuntimeException e) {
            log.warn("Starter kit delivery failed (ignored): {}", e.getMessage());
            return Optional.empty();
        }
    }
}
