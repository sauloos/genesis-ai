package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.model.Payment;
import ai.genesisbrands.service.CartService.CartItem;
import ai.genesisbrands.service.PaymentService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Charges through the existing {@link PaymentService}. In MOCK mode that records a succeeded
 * payment without Stripe. In TEST/LIVE it needs a {@link SavedCardCharger} (deferred): the
 * Checkout-session path cannot charge a client who is not on the Stripe page.
 */
@Slf4j
@Service
public class PaymentServiceGateway implements PaymentGateway {

    private final PaymentService payments;
    private final ObjectProvider<SavedCardCharger> saved;

    public PaymentServiceGateway(PaymentService payments, ObjectProvider<SavedCardCharger> saved) {
        this.payments = payments;
        this.saved = saved;
    }

    @Override
    public Charge charge(String clientRef, long amountCents, String currency, String idempotencyKey, String description) {
        if (payments.currentMode() == Payment.Mode.MOCK) {
            CartItem item = new CartItem("print-order", "print-order", "print-order", description, "Print order",
                amountCents, currency.toLowerCase(), null, null, null);
            var outcome = payments.startCheckout("print-" + idempotencyKey, "print-order", clientRef, List.of(item), null, null);
            return new Charge(outcome.payment().getId());
        }
        SavedCardCharger charger = saved.getIfAvailable();
        if (charger == null) {
            throw new OrderException(503, "Paying for print orders by card is not available yet.");
        }
        try {
            return new Charge(charger.charge(clientRef, amountCents, currency, idempotencyKey, description));
        } catch (RuntimeException e) {
            log.warn("Saved-card charge failed for client {}: {}", clientRef, e.getMessage());
            throw new OrderException(402, "Your card could not be charged. Please check your payment details.");
        }
    }

    @Override
    public void refund(String paymentRef, String reason) {
        SavedCardCharger charger = saved.getIfAvailable();
        if (charger != null && paymentRef != null) {
            charger.refund(paymentRef, reason);
        } else {
            // MOCK payments have nothing to return; a real refund needs the deferred SavedCardCharger.
            log.info("No refund issued for payment {} ({}): no saved-card charger", paymentRef, reason);
        }
    }
}
