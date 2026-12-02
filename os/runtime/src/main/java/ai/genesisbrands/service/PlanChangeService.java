package ai.genesisbrands.service;

import ai.genesisbrands.model.Payment;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * A subscriber changing plan within one product: checks the change ({@link CartService#planChange}),
 * moves the Stripe subscription ({@link PaymentService#changePlan}), which grants the new plan
 * through the usual completion trigger, then ends the old plan's grant through
 * {@link ClientGrantsProvider#revoke}. Who the client is and what they own are always server-side.
 */
@Service
@RequiredArgsConstructor
public class PlanChangeService {

    private static final Logger log = LoggerFactory.getLogger(PlanChangeService.class);

    private final CartService cartService;
    private final PaymentService paymentService;
    private final ObjectProvider<ClientGrantsProvider> grantsProvider;

    public record Result(String fromName, String toName, boolean upgrade, long chargedCents, String currency) {}

    /** @throws IllegalStateException with a message for the client when the change is refused */
    public Result change(String clientUserId, String productId, String optionId) {
        CartService.PlanChange change = cartService.planChange(productId, optionId, clientUserId);
        Payment payment = paymentService.changePlan(clientUserId, change.item(), change.upgrade());
        ClientGrantsProvider grants = grantsProvider.getIfAvailable();
        if (grants != null && change.from().getGrantKey() != null) {
            grants.revoke(clientUserId, change.from().getGrantKey());
        }
        log.info("Client {} changed plan {} -> {} (payment {})", clientUserId,
            change.from().getGrantKey(), change.to().getGrantKey(), payment.getId());
        return new Result(change.from().getName(), change.to().getName(), change.upgrade(),
            payment.getAmountCents(), payment.getCurrency());
    }
}
