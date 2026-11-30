package ai.genesisbrands.service;

import ai.genesisbrands.fulfilment.StarterKitTrigger;
import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.EngagementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Fires the core {@link StarterKitTrigger} when a client's package is delivered: the client holds
 * a package grant (a paid cart item whose key starts with {@code package.}) AND has an engagement
 * that is DONE and PAID with a chosen direction (the kit is designed in it). Active subscription
 * grants ({@code plan.*}) fire their own kits under the same condition. These facts become true in
 * any order, so this is called from the end of the orchestrator run, payment success, and every
 * place a direction is chosen.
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
    static final String PLAN_PREFIX = "plan.";

    private final ObjectProvider<StarterKitTrigger> trigger;
    private final ClientGrantRepository grants;
    private final EngagementRepository engagements;

    public StarterKitDelivery(ObjectProvider<StarterKitTrigger> trigger, ClientGrantRepository grants,
                              EngagementRepository engagements) {
        this.trigger = trigger;
        this.grants = grants;
        this.engagements = engagements;
    }

    /** Chooses the only direction of a one-direction package, so its kit is not held back waiting for a choice. */
    private SoleDirectionAutoChooser autoChooser;

    @Autowired(required = false)
    void setAutoChooser(SoleDirectionAutoChooser autoChooser) {
        this.autoChooser = autoChooser;
    }

    /** @return the package code the trigger was fired for, or empty when not (yet) deliverable. */
    public Optional<String> deliverForClient(String clientUserId) {
        try {
            if (clientUserId == null || clientUserId.isBlank()) return Optional.empty();
            StarterKitTrigger t = trigger.getIfAvailable();
            if (t == null) return Optional.empty();
            // Kits are designed in the chosen direction, so they wait for the choice (a one-direction
            // package is chosen for the client).
            boolean delivered = engagements.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId).stream()
                .filter(e -> e.getStatus() == Engagement.Status.DONE
                    && e.getPaymentStatus() == Engagement.PaymentStatus.PAID)
                .map(e -> autoChooser == null ? e : autoChooser.apply(e))
                .anyMatch(e -> e.getChosenDirection() != null && !e.getChosenDirection().isBlank());
            if (!delivered) return Optional.empty();
            Instant now = Instant.now();
            List<ClientGrant> active = grants.findAllByClientUserIdOrderByGrantedAtDesc(clientUserId).stream()
                .filter(g -> g.getGrantKey() != null)
                .filter(g -> g.getExpiresAt() == null || g.getExpiresAt().isAfter(now))
                .toList();
            Optional<String> pkg = active.stream().map(ClientGrant::getGrantKey)
                .filter(k -> k.startsWith(PACKAGE_PREFIX)).findFirst();
            pkg.ifPresent(code -> {
                log.info("Firing starter kit trigger for package {}", code);
                t.packageGranted(clientUserId, code);
            });
            // A subscription's kit is delivered too, once the client has a brand to design it in.
            active.stream().map(ClientGrant::getGrantKey).filter(k -> k.startsWith(PLAN_PREFIX)).distinct()
                .forEach(code -> {
                    log.info("Firing starter kit trigger for plan {}", code);
                    t.packageGranted(clientUserId, code);
                });
            return pkg;
        } catch (RuntimeException e) {
            log.warn("Starter kit delivery failed (ignored): {}", e.getMessage());
            return Optional.empty();
        }
    }
}
