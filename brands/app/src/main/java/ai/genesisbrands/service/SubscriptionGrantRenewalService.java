package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.platform.SubscriptionRenewalTrigger;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/** Extends plan.* grant expiry when a Stripe subscription renews. Called by PaymentService
 *  via the SubscriptionRenewalTrigger SPI when invoice.payment_succeeded fires. */
@Service
@RequiredArgsConstructor
public class SubscriptionGrantRenewalService implements SubscriptionRenewalTrigger {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionGrantRenewalService.class);

    private final PaymentRepository paymentRepo;
    private final ClientGrantRepository grantRepo;

    @Override
    public void onRenewal(String stripeSubscriptionId, Instant newExpiresAt) {
        paymentRepo.findFirstByStripeSubscriptionIdOrderByCreatedAtDesc(stripeSubscriptionId)
            .ifPresentOrElse(payment -> {
                String clientUserId = payment.getClientUserId();
                if (clientUserId == null) {
                    log.warn("Renewal for subscription {} — payment {} has no clientUserId, skipping", stripeSubscriptionId, payment.getId());
                    return;
                }
                List<ClientGrant> planGrants = grantRepo.findAllByClientUserIdAndGrantKeyStartingWith(clientUserId, "plan.");
                if (planGrants.isEmpty()) {
                    log.info("Renewal for subscription {} (client {}) — no plan.* grants to extend", stripeSubscriptionId, clientUserId);
                    return;
                }
                for (ClientGrant g : planGrants) {
                    // Only extend grants that were due to expire (recurring grants, not lifetime ones)
                    if (g.getExpiresAt() == null) continue;
                    g.setExpiresAt(newExpiresAt);
                    grantRepo.save(g);
                    log.info("Renewed grant {} ({}) for client {} to {}", g.getId(), g.getGrantKey(), clientUserId, newExpiresAt);
                }
            }, () -> log.warn("Renewal for subscription {} — no matching payment found, ignoring", stripeSubscriptionId));
    }
}
