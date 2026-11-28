package ai.genesisbrands.platform;

import java.time.Instant;

/**
 * Extension point: when Stripe fires {@code invoice.payment_succeeded} for a recurring
 * subscription, {@link ai.genesisbrands.service.PaymentService} calls this so the tenant
 * can extend the client's subscription grant. Core owns the event-verification and routing;
 * the tenant owns what a renewal means for its data model.
 */
public interface SubscriptionRenewalTrigger {

    /**
     * Called once per verified {@code invoice.payment_succeeded} event.
     *
     * @param stripeSubscriptionId the Stripe subscription that renewed
     * @param newExpiresAt         when the new period ends (Instant derived from
     *                             {@code current_period_end} in the invoice)
     */
    void onRenewal(String stripeSubscriptionId, Instant newExpiresAt);
}
