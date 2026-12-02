package ai.genesisbrands.service;

import ai.genesisbrands.model.Payment;
import ai.genesisbrands.platform.PaymentCompletionTrigger;
import ai.genesisbrands.platform.SubscriptionRenewalTrigger;
import ai.genesisbrands.repository.PaymentRepository;
import ai.genesisbrands.service.CartService.CartItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stripe.Stripe;
import com.stripe.exception.SignatureVerificationException;
import com.stripe.exception.StripeException;
import com.stripe.model.Event;
import com.stripe.model.EventDataObjectDeserializer;
import com.stripe.model.Invoice;
import com.stripe.model.Subscription;
import com.stripe.model.checkout.Session;
import com.stripe.net.Webhook;
import com.stripe.param.SubscriptionUpdateParams;
import com.stripe.param.checkout.SessionCreateParams;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Charges for a FlowSession's whole cart (one or more CartService.CartItem selections) in
 * a single Stripe Checkout — or, when genesis.payments.mode=MOCK (the default), simulates
 * a successful payment without ever contacting Stripe. Mirrors the
 * genesis.flow.mock-brand-results pattern so the payment widget can be exercised
 * end-to-end in the live page flow at zero cost and without a Stripe account. TEST and
 * LIVE both go through real Stripe Checkout; which of the two configured secret keys is
 * used is driven by this same mode property, so switching from test to live traffic is a
 * single property flip rather than a key swap. A cart with any recurring item uses
 * SUBSCRIPTION mode (Stripe allows one-time price_data line items alongside recurring
 * ones there); an all-one-time cart uses PAYMENT mode.
 */
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final PaymentRepository paymentRepo;
    private final ObjectMapper objectMapper;
    private final Optional<PaymentCompletionTrigger> paymentCompletionTrigger;
    private final Optional<SubscriptionRenewalTrigger> renewalTrigger;

    @Value("${genesis.payments.mode:MOCK}")
    private String modeProperty;

    @Value("${stripe.test-secret-key:}")
    private String testSecretKey;

    @Value("${stripe.live-secret-key:}")
    private String liveSecretKey;

    @Value("${stripe.test-webhook-secret:}")
    private String testWebhookSecret;

    @Value("${stripe.live-webhook-secret:}")
    private String liveWebhookSecret;

    public Payment.Mode currentMode() {
        try {
            return Payment.Mode.valueOf(modeProperty.trim().toUpperCase());
        } catch (Exception e) {
            return Payment.Mode.MOCK;
        }
    }

    public CheckoutOutcome startCheckout(String token, String widgetId, String clientUserId,
                                          List<CartItem> cart, String successUrl, String cancelUrl) {
        if (cart.isEmpty()) {
            throw new IllegalStateException("Your cart is empty");
        }
        String currency = cart.get(0).currency();
        boolean mixedCurrency = cart.stream().anyMatch(i -> !currency.equalsIgnoreCase(i.currency()));
        if (mixedCurrency) {
            throw new IllegalStateException("Cart items must share a single currency");
        }
        long totalCents = dueToday(cart);
        boolean recurring = cart.stream().anyMatch(i -> i.billingInterval() != null && !i.billingInterval().isBlank());

        Payment payment = new Payment();
        payment.setId(UUID.randomUUID().toString());
        payment.setFlowSessionToken(token);
        payment.setWidgetId(widgetId);
        payment.setCartJson(writeCart(cart));
        payment.setAmountCents(totalCents);
        payment.setCurrency(currency);
        payment.setClientUserId(clientUserId);

        Payment.Mode mode = currentMode();
        payment.setMode(mode);

        if (mode == Payment.Mode.MOCK) {
            payment.setStatus(Payment.Status.SUCCEEDED);
            paymentRepo.save(payment);
            notifyPaymentSucceeded(payment);
            return new CheckoutOutcome(payment, null);
        }

        String secretKey = secretKeyFor(mode);
        if (secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("Stripe " + mode + " secret key is not configured");
        }
        Stripe.apiKey = secretKey;

        SessionCreateParams.Builder paramsBuilder = SessionCreateParams.builder()
            .setMode(recurring ? SessionCreateParams.Mode.SUBSCRIPTION : SessionCreateParams.Mode.PAYMENT)
            .setSuccessUrl(successUrl)
            .setCancelUrl(cancelUrl)
            .putMetadata("paymentId", payment.getId());

        for (CartItem item : cart) {
            boolean itemRecurring = item.billingInterval() != null && !item.billingInterval().isBlank();
            SessionCreateParams.LineItem.PriceData.Builder priceData = SessionCreateParams.LineItem.PriceData.builder()
                .setCurrency(item.currency())
                .setUnitAmount(item.priceCents())
                .setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
                    .setName(item.productName() + " — " + item.optionName())
                    .build());
            if (itemRecurring) {
                priceData.setRecurring(SessionCreateParams.LineItem.PriceData.Recurring.builder()
                    .setInterval(mapInterval(item.billingInterval()))
                    .build());
            }
            paramsBuilder.addLineItem(SessionCreateParams.LineItem.builder()
                .setQuantity(1L)
                .setPriceData(priceData.build())
                .build());
        }

        // A plan bought with a package (or during its honeymoon) is free until the honeymoon ends.
        // One-time items in the same Checkout are still charged now, on the first invoice.
        int trialDays = cart.stream().filter(CartItem::recurring)
            .map(CartItem::trialDays).filter(java.util.Objects::nonNull).mapToInt(Integer::intValue).max().orElse(0);
        if (recurring && trialDays > 0) {
            paramsBuilder.setSubscriptionData(SessionCreateParams.SubscriptionData.builder()
                .setTrialPeriodDays((long) trialDays).build());
        }

        SessionCreateParams params = paramsBuilder.build();

        try {
            Session session = Session.create(params);
            payment.setStripeCheckoutSessionId(session.getId());
            paymentRepo.save(payment);
            return new CheckoutOutcome(payment, session.getUrl());
        } catch (StripeException e) {
            payment.setStatus(Payment.Status.FAILED);
            paymentRepo.save(payment);
            throw new IllegalStateException("Stripe checkout could not be started: " + e.getMessage(), e);
        }
    }

    public Payment status(String token, String widgetId) {
        Payment payment = paymentRepo.findFirstByFlowSessionTokenAndWidgetIdOrderByCreatedAtDesc(token, widgetId)
            .orElse(null);
        if (payment != null && payment.getStatus() == Payment.Status.PENDING
                && payment.getMode() != Payment.Mode.MOCK && payment.getStripeCheckoutSessionId() != null) {
            refreshFromStripe(payment);
        }
        return payment;
    }

    /** Verifies the signature against the given mode's configured webhook secret before
     *  trusting the payload — called by the mode-specific webhook route (Stripe test-mode
     *  and live-mode events are delivered to separate endpoints, each with its own secret,
     *  so the mode never has to be guessed from the payload). */
    public void handleWebhook(Payment.Mode mode, String payload, String signatureHeader) {
        String webhookSecret = mode == Payment.Mode.LIVE ? liveWebhookSecret : testWebhookSecret;
        if (webhookSecret == null || webhookSecret.isBlank()) {
            throw new IllegalStateException("Stripe " + mode + " webhook secret is not configured");
        }
        Event event;
        try {
            event = Webhook.constructEvent(payload, signatureHeader, webhookSecret);
        } catch (SignatureVerificationException e) {
            throw new IllegalArgumentException("Invalid Stripe webhook signature", e);
        }
        EventDataObjectDeserializer deserializer = event.getDataObjectDeserializer();
        switch (event.getType()) {
            case "checkout.session.completed", "checkout.session.expired" ->
                deserializer.getObject().filter(o -> o instanceof Session).map(o -> (Session) o).ifPresent(session ->
                    paymentRepo.findByStripeCheckoutSessionId(session.getId()).ifPresent(payment -> {
                        if ("checkout.session.expired".equals(event.getType())) {
                            payment.setStatus(Payment.Status.CANCELED);
                            paymentRepo.save(payment);
                        } else {
                            applySessionStatus(payment, session);
                        }
                    }));
            case "invoice.payment_succeeded" ->
                deserializer.getObject().filter(o -> o instanceof Invoice).map(o -> (Invoice) o).ifPresent(invoice -> {
                    String subId = invoice.getParent() != null
                        && invoice.getParent().getSubscriptionDetails() != null
                        ? invoice.getParent().getSubscriptionDetails().getSubscription()
                        : null;
                    Long periodEnd = invoice.getLines() != null
                        && invoice.getLines().getData() != null
                        && !invoice.getLines().getData().isEmpty()
                        ? invoice.getLines().getData().get(0).getPeriod() != null
                          ? invoice.getLines().getData().get(0).getPeriod().getEnd()
                          : null
                        : null;
                    if (subId == null) return;
                    Instant expires = periodEnd != null ? Instant.ofEpochSecond(periodEnd) : Instant.now().plusSeconds(31L * 86400);
                    renewalTrigger.ifPresent(t -> t.onRenewal(subId, expires));
                });
            default -> { /* other events are ignored */ }
        }
    }

    private void refreshFromStripe(Payment payment) {
        String secretKey = secretKeyFor(payment.getMode());
        if (secretKey == null || secretKey.isBlank()) return;
        Stripe.apiKey = secretKey;
        try {
            Session session = Session.retrieve(payment.getStripeCheckoutSessionId());
            applySessionStatus(payment, session);
        } catch (StripeException e) {
            log.warn("Could not refresh payment {} from Stripe: {}", payment.getId(), e.getMessage());
        }
    }

    private void applySessionStatus(Payment payment, Session session) {
        if (payment.getStatus() != Payment.Status.PENDING) return;
        if ("paid".equals(session.getPaymentStatus()) || "complete".equals(session.getStatus())) {
            payment.setStatus(Payment.Status.SUCCEEDED);
            payment.setStripePaymentIntentId(session.getPaymentIntent());
            if (session.getSubscription() != null) {
                payment.setStripeSubscriptionId(session.getSubscription());
            }
            paymentRepo.save(payment);
            notifyPaymentSucceeded(payment);
        } else if ("expired".equals(session.getStatus())) {
            payment.setStatus(Payment.Status.CANCELED);
            paymentRepo.save(payment);
        }
    }

    private void notifyPaymentSucceeded(Payment payment) {
        List<CartItem> cart = List.of();
        try {
            if (payment.getCartJson() != null && !payment.getCartJson().isBlank()) {
                cart = objectMapper.readValue(payment.getCartJson(),
                    new com.fasterxml.jackson.core.type.TypeReference<List<CartItem>>() {});
            }
        } catch (Exception e) {
            log.warn("Payment {} cart snapshot unreadable; completing without grants", payment.getId());
        }
        List<CartItem> paid = cart;
        paymentCompletionTrigger.ifPresent(t ->
            t.onPaymentSucceeded(payment.getId(), payment.getFlowSessionToken(), payment.getClientUserId(), paid));
    }

    /**
     * Creates a Stripe Customer Portal session for the given client. Looks up the most
     * recent succeeded payment with a Stripe subscription ID, retrieves the subscription
     * to obtain the Stripe customer ID, and creates a portal session with the given
     * returnUrl. Returns {@code null} when no Stripe subscription exists for this client
     * or when Stripe is not configured (MOCK mode / blank secret key).
     */
    public String createBillingPortalSession(String clientUserId, String returnUrl) {
        List<Payment> succeeded = paymentRepo.findByClientUserIdAndStatus(clientUserId, Payment.Status.SUCCEEDED);
        String subscriptionId = succeeded.stream()
            .filter(p -> p.getStripeSubscriptionId() != null && !p.getStripeSubscriptionId().isBlank())
            .max(Comparator.comparing(Payment::getCreatedAt))
            .map(Payment::getStripeSubscriptionId)
            .orElse(null);

        if (subscriptionId == null) {
            return null;
        }

        Payment.Mode mode = currentMode();
        String secretKey = secretKeyFor(mode);
        if (secretKey == null || secretKey.isBlank()) {
            return null;
        }

        Stripe.apiKey = secretKey;
        try {
            Subscription subscription = Subscription.retrieve(subscriptionId);
            String customerId = subscription.getCustomer();

            com.stripe.param.billingportal.SessionCreateParams params =
                com.stripe.param.billingportal.SessionCreateParams.builder()
                    .setCustomer(customerId)
                    .setReturnUrl(returnUrl)
                    .build();

            com.stripe.model.billingportal.Session portalSession =
                com.stripe.model.billingportal.Session.create(params);

            return portalSession.getUrl();
        } catch (StripeException e) {
            log.warn("Could not create billing portal session for client {}: {}", clientUserId, e.getMessage());
            return null;
        }
    }

    /**
     * Moves a subscriber's Stripe subscription to another plan's price and records the change as a
     * succeeded {@link Payment} whose cart is the new plan, so the tenant grants it through the
     * usual {@link PaymentCompletionTrigger}. The subscription is the client's own (their latest
     * succeeded payment with one), never one named by a request.
     * <ul>
     *   <li>While the subscription is trialing nothing is charged now; the new price applies from
     *       the first charge.</li>
     *   <li>An upgrade charges the prorated difference straight away and fails if the card does.</li>
     *   <li>A downgrade leaves the unused part of this period as credit on the next bill.</li>
     * </ul>
     * In MOCK mode only the payment is recorded. The flow-session token is a synthetic
     * {@code plan-change-…} one, so no flow session's engagements are marked paid by it.
     *
     * @throws IllegalStateException when the client has no Stripe subscription or Stripe refuses
     */
    public Payment changePlan(String clientUserId, CartItem plan, boolean upgrade) {
        Payment payment = new Payment();
        payment.setId(UUID.randomUUID().toString());
        payment.setFlowSessionToken("plan-change-" + payment.getId());
        payment.setWidgetId("plan-change");
        payment.setCartJson(writeCart(List.of(plan)));
        payment.setAmountCents(0);
        payment.setCurrency(plan.currency());
        payment.setClientUserId(clientUserId);
        Payment.Mode mode = currentMode();
        payment.setMode(mode);
        payment.setStatus(Payment.Status.SUCCEEDED);

        String subscriptionId = latestSubscriptionId(clientUserId);
        if (mode != Payment.Mode.MOCK) {
            String secretKey = secretKeyFor(mode);
            if (secretKey == null || secretKey.isBlank()) {
                throw new IllegalStateException("Stripe " + mode + " secret key is not configured");
            }
            if (subscriptionId == null) throw new IllegalStateException("We could not find your subscription");
            Stripe.apiKey = secretKey;
            try {
                Subscription sub = Subscription.retrieve(subscriptionId);
                if (sub.getItems() == null || sub.getItems().getData().isEmpty()) {
                    throw new IllegalStateException("We could not find your subscription");
                }
                boolean trialing = "trialing".equals(sub.getStatus());
                com.stripe.model.Product product = com.stripe.model.Product.create(
                    com.stripe.param.ProductCreateParams.builder()
                        .setName(plan.productName() + " \u2014 " + plan.optionName()).build());
                SubscriptionUpdateParams.Builder params = SubscriptionUpdateParams.builder()
                    .addItem(SubscriptionUpdateParams.Item.builder()
                        .setId(sub.getItems().getData().get(0).getId())
                        .setPriceData(SubscriptionUpdateParams.Item.PriceData.builder()
                            .setCurrency(plan.currency().toLowerCase())
                            .setProduct(product.getId())
                            .setUnitAmount(plan.priceCents())
                            .setRecurring(SubscriptionUpdateParams.Item.PriceData.Recurring.builder()
                                .setInterval(SubscriptionUpdateParams.Item.PriceData.Recurring.Interval.valueOf(
                                    mapInterval(plan.billingInterval()).name()))
                                .build())
                            .build())
                        .build())
                    .putMetadata("planChangePaymentId", payment.getId());
                if (trialing) {
                    params.setProrationBehavior(SubscriptionUpdateParams.ProrationBehavior.NONE);
                } else if (upgrade) {
                    params.setProrationBehavior(SubscriptionUpdateParams.ProrationBehavior.ALWAYS_INVOICE)
                        .setPaymentBehavior(SubscriptionUpdateParams.PaymentBehavior.ERROR_IF_INCOMPLETE);
                } else {
                    params.setProrationBehavior(SubscriptionUpdateParams.ProrationBehavior.CREATE_PRORATIONS);
                }
                Subscription updated = sub.update(params.build());
                if (upgrade && !trialing && updated.getLatestInvoice() != null) {
                    Invoice invoice = Invoice.retrieve(updated.getLatestInvoice());
                    if (invoice.getAmountPaid() != null) payment.setAmountCents(invoice.getAmountPaid());
                }
            } catch (StripeException e) {
                log.warn("Plan change for client {} refused by Stripe: {}", clientUserId, e.getMessage());
                throw new IllegalStateException(upgrade
                    ? "Your card was not charged and your plan is unchanged: " + e.getMessage()
                    : "Your plan is unchanged: " + e.getMessage(), e);
            }
        }
        payment.setStripeSubscriptionId(subscriptionId);
        paymentRepo.save(payment);
        notifyPaymentSucceeded(payment);
        return payment;
    }

    private String latestSubscriptionId(String clientUserId) {
        return paymentRepo.findByClientUserIdAndStatus(clientUserId, Payment.Status.SUCCEEDED).stream()
            .filter(p -> p.getStripeSubscriptionId() != null && !p.getStripeSubscriptionId().isBlank())
            .max(Comparator.comparing(Payment::getCreatedAt))
            .map(Payment::getStripeSubscriptionId)
            .orElse(null);
    }

    /**
     * Charges the client's saved Stripe card off-session (print orders; the client is not on a
     * Stripe page). The customer is found through the client's own earlier subscription or
     * payment intent, never from a request. Idempotent on {@code idempotencyKey} (Stripe key).
     * Inert in MOCK mode (callers use {@link #startCheckout} there). VERIFY against a Stripe
     * test account before enabling in LIVE.
     *
     * @return the PaymentIntent id, stored as the order's payment reference
     * @throws IllegalStateException when Stripe is not configured, the client has no saved card or the charge fails
     */
    public String chargeSavedCard(String clientUserId, long amountCents, String currency,
                                  String idempotencyKey, String description) {
        Payment.Mode mode = currentMode();
        String secretKey = secretKeyFor(mode);
        if (mode == Payment.Mode.MOCK || secretKey == null || secretKey.isBlank()) {
            throw new IllegalStateException("Stripe is not configured");
        }
        Stripe.apiKey = secretKey;
        try {
            String customerId = savedCustomerId(clientUserId);
            if (customerId == null) throw new IllegalStateException("No saved card for this client");
            com.stripe.model.Customer customer = com.stripe.model.Customer.retrieve(customerId);
            String method = customer.getInvoiceSettings() == null ? null : customer.getInvoiceSettings().getDefaultPaymentMethod();
            if (method == null) {
                var methods = customer.listPaymentMethods(com.stripe.param.CustomerListPaymentMethodsParams.builder()
                    .setType(com.stripe.param.CustomerListPaymentMethodsParams.Type.CARD).setLimit(1L).build());
                if (methods.getData().isEmpty()) throw new IllegalStateException("No saved card for this client");
                method = methods.getData().get(0).getId();
            }
            com.stripe.param.PaymentIntentCreateParams params = com.stripe.param.PaymentIntentCreateParams.builder()
                .setAmount(amountCents).setCurrency(currency.toLowerCase())
                .setCustomer(customerId).setPaymentMethod(method)
                .setOffSession(true).setConfirm(true)
                .setDescription(description)
                .putMetadata("clientUserId", clientUserId)
                .build();
            com.stripe.model.PaymentIntent pi = com.stripe.model.PaymentIntent.create(params,
                com.stripe.net.RequestOptions.builder().setIdempotencyKey("print-" + idempotencyKey).build());
            if (!"succeeded".equals(pi.getStatus())) {
                throw new IllegalStateException("Charge not completed: " + pi.getStatus());
            }
            Payment payment = new Payment();
            payment.setId(UUID.randomUUID().toString());
            payment.setFlowSessionToken("print-" + idempotencyKey);
            payment.setWidgetId("print-order");
            payment.setCartJson("[]");
            payment.setAmountCents(amountCents);
            payment.setCurrency(currency);
            payment.setClientUserId(clientUserId);
            payment.setMode(mode);
            payment.setStatus(Payment.Status.SUCCEEDED);
            payment.setStripePaymentIntentId(pi.getId());
            paymentRepo.save(payment);
            return pi.getId();
        } catch (StripeException e) {
            throw new IllegalStateException("Stripe charge failed: " + e.getMessage(), e);
        }
    }

    /** Refunds a PaymentIntent made by {@link #chargeSavedCard}. */
    public void refundPaymentIntent(String paymentIntentId) {
        String secretKey = secretKeyFor(currentMode());
        if (currentMode() == Payment.Mode.MOCK || secretKey == null || secretKey.isBlank()) return;
        Stripe.apiKey = secretKey;
        try {
            com.stripe.model.Refund.create(com.stripe.param.RefundCreateParams.builder().setPaymentIntent(paymentIntentId).build());
        } catch (StripeException e) {
            throw new IllegalStateException("Stripe refund failed: " + e.getMessage(), e);
        }
    }

    private String savedCustomerId(String clientUserId) throws StripeException {
        List<Payment> succeeded = paymentRepo.findByClientUserIdAndStatus(clientUserId, Payment.Status.SUCCEEDED);
        Optional<Payment> sub = succeeded.stream()
            .filter(p -> p.getStripeSubscriptionId() != null && !p.getStripeSubscriptionId().isBlank())
            .max(Comparator.comparing(Payment::getCreatedAt));
        if (sub.isPresent()) return Subscription.retrieve(sub.get().getStripeSubscriptionId()).getCustomer();
        Optional<Payment> pi = succeeded.stream()
            .filter(p -> p.getStripePaymentIntentId() != null && !p.getStripePaymentIntentId().isBlank())
            .max(Comparator.comparing(Payment::getCreatedAt));
        return pi.isPresent() ? com.stripe.model.PaymentIntent.retrieve(pi.get().getStripePaymentIntentId()).getCustomer() : null;
    }

    private String secretKeyFor(Payment.Mode mode) {
        return mode == Payment.Mode.LIVE ? liveSecretKey : testSecretKey;
    }

    private String writeCart(List<CartItem> cart) {
        try {
            return objectMapper.writeValueAsString(cart);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize cart snapshot", e);
        }
    }

    private SessionCreateParams.LineItem.PriceData.Recurring.Interval mapInterval(String billingInterval) {
        return switch (billingInterval.toLowerCase()) {
            case "year", "yearly", "annual" -> SessionCreateParams.LineItem.PriceData.Recurring.Interval.YEAR;
            case "week", "weekly" -> SessionCreateParams.LineItem.PriceData.Recurring.Interval.WEEK;
            case "day", "daily" -> SessionCreateParams.LineItem.PriceData.Recurring.Interval.DAY;
            default -> SessionCreateParams.LineItem.PriceData.Recurring.Interval.MONTH;
        };
    }

    /** What the client pays now: every item, except a recurring one still in its free trial. */
    public static long dueToday(List<CartItem> cart) {
        return cart.stream().filter(i -> !(i.recurring() && i.trialDays() != null && i.trialDays() > 0))
            .mapToLong(CartItem::priceCents).sum();
    }

    public record CheckoutOutcome(Payment payment, String checkoutUrl) {}
}
