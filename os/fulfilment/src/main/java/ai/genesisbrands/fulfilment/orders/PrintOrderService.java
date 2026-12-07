package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.credit.PrintCreditService;
import org.springframework.beans.factory.annotation.Autowired;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PricingService.QuoteLine;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintOrderLine;
import ai.genesisbrands.fulfilment.PrintOrderLineRepository;
import ai.genesisbrands.fulfilment.PrintOrderRepository;
import ai.genesisbrands.fulfilment.PrintRouter;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ShippingAddress;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.fulfilment.routing.PartnerVariants;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintPartnerException;
import ai.genesisbrands.platform.print.ShipTo;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Places, holds, submits, tracks and cancels print orders. It prices only through
 * {@link PricingService} (a client never supplies an amount) and talks to partners only through
 * {@link PrintPartner} beans picked by {@link PrintRouter}.
 * <p>
 * Lifecycle: {@link #place} validates, creates the order {@code ORDERED} with
 * {@code holdUntil = now + hold} (the client's cancel window) and charges once per idempotency
 * key. {@link #submitDue} (run by {@link PrintOrderScheduler}) submits each paid order whose hold
 * has passed, one partner order per line, retrying retryable partner errors with backoff.
 * {@code submittedAt} doubles as a claim so one replica submits an order, and so that submission
 * and a client cancel cannot both win.
 */
@Slf4j
@Service
public class PrintOrderService {

    private static final ObjectMapper JSON = new ObjectMapper();
    static final long MAX_BACKOFF_MINUTES = 60;

    private final PrintOrderRepository orders;
    private final PrintOrderLineRepository lines;
    private final ClientResourceRepository resources;
    private final PrintTemplateRepository templates;
    private final ShippingAddressRepository addresses;
    private final PricingService pricing;
    private final PrintRouter router;
    private final PaymentGateway payments;
    private final OrderNotifier notifier;
    private final ObjectProvider<PrintPartner> partners;
    private final ObjectProvider<PrintFileLinks> fileLinks;
    private final Duration hold;
    private final int maxAttempts;

    public PrintOrderService(PrintOrderRepository orders, PrintOrderLineRepository lines,
                             ClientResourceRepository resources, PrintTemplateRepository templates,
                             ShippingAddressRepository addresses, PricingService pricing, PrintRouter router,
                             PaymentGateway payments, OrderNotifier notifier, ObjectProvider<PrintPartner> partners,
                             ObjectProvider<PrintFileLinks> fileLinks,
                             @Value("${genesis.fulfilment.order-hold:PT1H}") Duration hold,
                             @Value("${genesis.fulfilment.orders.max-attempts:6}") int maxAttempts) {
        this.orders = orders;
        this.lines = lines;
        this.resources = resources;
        this.templates = templates;
        this.addresses = addresses;
        this.pricing = pricing;
        this.router = router;
        this.payments = payments;
        this.notifier = notifier;
        this.partners = partners;
        this.fileLinks = fileLinks;
        this.hold = hold;
        this.maxAttempts = maxAttempts;
    }

    private PrintCreditService credit;
    private PreparedPrintFiles prepared;

    /** Optional: builds per-partner files (a book's cover and inside) from the asset's own file. */
    @Autowired(required = false)
    public void setPreparedPrintFiles(PreparedPrintFiles prepared) {
        this.prepared = prepared;
    }

    /** Optional: print credit pays for an order before the card does. */
    @Autowired(required = false)
    public void setCredit(PrintCreditService credit) {
        this.credit = credit;
    }

    // ---------------------------------------------------------------- place

    /**
     * Places an order for an accepted quote.
     *
     * @param clientRef         the logged-in client (resolved server-side, never from the request body)
     * @param quoteId           a quote from {@link PricingService}
     * @param proofApproved     the client confirmed the proofs; must be true
     * @param idempotencyKey    repeating a call with the same key returns the first order
     * @param shippingAddressId one of the client's saved addresses
     */
    public PrintOrder place(String clientRef, String quoteId, boolean proofApproved, String idempotencyKey,
                            String shippingAddressId) {
        return place(clientRef, quoteId, proofApproved, idempotencyKey, shippingAddressId, null, null);
    }

    /** The order already placed under {@code idempotencyKey} by this client, so a replay can return it unchanged. */
    public Optional<PrintOrder> replayOf(String clientRef, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) return Optional.empty();
        return orders.findByIdempotencyKey(idempotencyKey).map(o -> sameClient(o, clientRef));
    }

    /**
     * As {@link #place(String, String, boolean, String, String)} for an order a connector key placed:
     * the key id is stored on the order (it counts toward the key's spending cap) and the
     * confirmation email says which key placed it.
     */
    public PrintOrder place(String clientRef, String quoteId, boolean proofApproved, String idempotencyKey,
                            String shippingAddressId, String connectorKeyId, String connectorKeyLabel) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw OrderException.invalid("An idempotency key is required.");
        Optional<PrintOrder> existing = orders.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) return sameClient(existing.get(), clientRef);
        if (!proofApproved) throw OrderException.invalid("Please approve the proofs before ordering.");
        if (quoteId == null || quoteId.isBlank()) throw OrderException.invalid("A quote is required.");

        Quote quote = pricing.findQuote(quoteId).orElseThrow(() -> OrderException.notFound("That quote is no longer available."));
        return placeFor(clientRef, quote, null, idempotencyKey, shippingAddressId, connectorKeyId, connectorKeyLabel);
    }

    /**
     * Places one order for a quote the caller already holds (a basket's checkout quote, which spans
     * several products): the same hold, credit, payment and email as {@link #place}. The caller has
     * checked every proof; this still refuses an item without an approved proof.
     *
     * @param lineOptions the options JSON of each quote line (a basket line's own size or colour),
     *                    in quote line order; null keeps each product's own options
     */
    public PrintOrder placeQuoted(String clientRef, Quote quote, List<String> lineOptions, String idempotencyKey,
                                  String shippingAddressId, String connectorKeyId, String connectorKeyLabel) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw OrderException.invalid("An idempotency key is required.");
        Optional<PrintOrder> existing = orders.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) return sameClient(existing.get(), clientRef);
        if (quote == null) throw OrderException.invalid("A quote is required.");
        if (lineOptions != null && (quote.lines() == null || lineOptions.size() != quote.lines().size())) {
            throw new OrderException(500, "The options do not match the quote.");
        }
        return placeFor(clientRef, quote, lineOptions, idempotencyKey, shippingAddressId, connectorKeyId, connectorKeyLabel);
    }

    private PrintOrder placeFor(String clientRef, Quote quote, List<String> lineOptions, String idempotencyKey,
                                String shippingAddressId, String connectorKeyId, String connectorKeyLabel) {
        if (quote.expiresAt() == null || !quote.expiresAt().isAfter(Instant.now())) {
            throw OrderException.conflict("That quote has expired. Please get a new price.");
        }
        if (quote.lines() == null || quote.lines().isEmpty()) throw OrderException.invalid("The quote has no items.");
        ShippingAddress address = addresses.findByIdAndClientRef(shippingAddressId == null ? "" : shippingAddressId, clientRef)
            .orElseThrow(() -> OrderException.invalid("Choose a shipping address."));
        List<ClientResource> picked = new ArrayList<>();
        for (QuoteLine ql : quote.lines()) {
            ClientResource r = resources.findByIdAndClientRef(ql.resourceId(), clientRef)
                .orElseThrow(() -> OrderException.invalid("An item in this quote is not yours."));
            requireApproved(r);
            picked.add(r);
        }

        Instant now = Instant.now();
        PrintOrder order = new PrintOrder();
        order.setClientRef(clientRef);
        order.setIdempotencyKey(idempotencyKey);
        order.setConnectorKeyId(connectorKeyId);
        order.setQuoteId(quote.id());
        order.setCurrency(quote.currency());
        order.setShipping(quote.shipping());
        order.setTax(quote.tax());
        order.setTotal(quote.total());
        order.setSubtotal(quote.lines().stream().map(QuoteLine::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add));
        order.setShippingAddressId(address.getId());
        order.setShipToJson(writeJson(toShipTo(address)));
        order.setHoldUntil(now.plus(hold));
        order.setSubmittedAt(now); // claimed while unpaid, so the scheduler cannot touch it
        order.setSubmitAttempts(0);
        try {
            order = orders.saveAndFlush(order);
        } catch (DataIntegrityViolationException race) {
            return sameClient(orders.findByIdempotencyKey(idempotencyKey).orElseThrow(() -> race), clientRef);
        }

        List<PrintOrderLine> saved = new ArrayList<>();
        for (int i = 0; i < quote.lines().size(); i++) {
            QuoteLine ql = quote.lines().get(i);
            ClientResource r = picked.get(i);
            PrintOrderLine line = new PrintOrderLine();
            line.setOrderId(order.getId());
            line.setResourceId(r.getId());
            line.setTemplateId(r.getTemplateId());
            line.setQuantity(ql.quantity());
            line.setOptionsJson(lineOptions == null ? r.getOptionsJson() : lineOptions.get(i));
            line.setUnitPrice(ql.unitPrice());
            line.setLineTotal(ql.lineTotal());
            saved.add(lines.save(line));
        }

        BigDecimal fromCredit = credit == null ? BigDecimal.ZERO
            : credit.spend(clientRef, order.getCurrency(), order.getTotal(), order.getId());
        order.setCreditApplied(fromCredit.signum() > 0 ? fromCredit : null);
        BigDecimal due = order.getTotal().subtract(fromCredit);
        try {
            if (due.signum() > 0) {
                var charge = payments.charge(clientRef, cents(due), order.getCurrency(),
                    idempotencyKey, "Print order " + order.getId());
                order.setPaymentRef(charge.ref());
            } else {
                order.setPaymentRef(PrintOrder.CREDIT_ONLY_PAYMENT);
            }
        } catch (RuntimeException e) {
            if (fromCredit.signum() > 0) credit.giveBack(order.getId());
            lines.deleteAll(saved);
            orders.delete(order);
            throw e;
        }
        order.setSubmittedAt(null);
        order = orders.save(order);
        for (ClientResource r : picked) {
            r.setStatus(ClientResource.ORDERED);
            resources.save(r);
        }
        if (connectorKeyId == null) notifier.confirmed(order, address.getEmail());
        else notifier.confirmed(order, address.getEmail(), connectorKeyLabel == null ? connectorKeyId : connectorKeyLabel);
        return order;
    }

    private static void requireApproved(ClientResource r) {
        if (r.getRetiredAt() != null) {
            throw OrderException.conflict("A product in this order is retired. Restore it to order it.");
        }
        if (!proofApproved(r)) {
            throw OrderException.conflict("Every item needs an approved proof before it can be ordered.");
        }
    }

    /**
     * Whether the client approved the proof of the product's current design: the check every order
     * makes. An ordered resource keeps its approved proof (options are locked once ordered), so
     * Reorder works. A design change sets the product back to DRAFT and clears the approval.
     */
    public static boolean proofApproved(ClientResource r) {
        boolean approved = ClientResource.APPROVED.equals(r.getStatus()) || ClientResource.ORDERED.equals(r.getStatus());
        return approved && r.getProofApprovedAt() != null;
    }

    private static PrintOrder sameClient(PrintOrder o, String clientRef) {
        if (!o.getClientRef().equals(clientRef)) throw OrderException.conflict("That idempotency key is already used.");
        return o;
    }

    // ---------------------------------------------------------------- cancel

    /** Client cancel: only while the order is held. Refunds the payment. */
    public PrintOrder cancelByClient(String clientRef, String orderId) {
        PrintOrder o = orders.findByIdAndClientRef(orderId, clientRef).orElseThrow(() -> OrderException.notFound("Order not found."));
        if (PrintOrder.CANCELLED.equals(o.getStatus())) return o;
        Instant now = Instant.now();
        boolean inHold = PrintOrder.ORDERED.equals(o.getStatus()) && o.getSubmittedAt() == null
            && o.getHoldUntil() != null && now.isBefore(o.getHoldUntil());
        // claimForSubmit is the mutex with the scheduler: whoever wins it owns the order.
        if (!inHold || orders.claimForSubmit(o.getId(), now) != 1) {
            throw OrderException.conflict("This order is already in production and can no longer be cancelled.");
        }
        return finishCancel(o.getId(), "Cancelled by the client");
    }

    /** Admin cancel: any live order. Asks each partner to cancel; throws when one is too late. */
    public PrintOrder cancelByAdmin(String orderId) {
        PrintOrder o = orders.findById(orderId).orElseThrow(() -> OrderException.notFound("Order not found."));
        if (PrintOrder.CANCELLED.equals(o.getStatus())) return o;
        if (PrintOrder.SHIPPED.equals(o.getStatus()) || PrintOrder.DELIVERED.equals(o.getStatus())) {
            throw OrderException.conflict("A shipped order cannot be cancelled.");
        }
        orders.claimForSubmit(o.getId(), Instant.now()); // best effort: stops a scheduler run racing us
        for (PrintOrderLine line : lines.findByOrderId(o.getId())) {
            if (line.getPartnerRef() == null || PrintOrder.CANCELLED.equals(line.getStatus())) continue;
            PrintPartner p = partner(line.getPartnerId());
            if (p == null) throw OrderException.conflict("The partner for a line is not available to cancel it.");
            boolean ok;
            try {
                ok = p.cancel(line.getPartnerRef());
            } catch (PrintPartnerException e) {
                throw OrderException.conflict("The partner could not cancel: " + e.getMessage());
            }
            if (!ok) throw OrderException.conflict("A line is already in production and cannot be cancelled.");
        }
        return finishCancel(o.getId(), "Cancelled by an administrator");
    }

    private PrintOrder finishCancel(String orderId, String reason) {
        PrintOrder o = orders.findById(orderId).orElseThrow();
        for (PrintOrderLine line : lines.findByOrderId(orderId)) {
            line.setStatus(PrintOrder.CANCELLED);
            lines.save(line);
            resources.findById(line.getResourceId()).ifPresent(r -> {
                if (ClientResource.ORDERED.equals(r.getStatus())) {
                    r.setStatus(ClientResource.APPROVED);
                    resources.save(r);
                }
            });
        }
        o.setStatus(PrintOrder.CANCELLED);
        o.setCancelledAt(Instant.now());
        o = orders.save(o);
        if (credit != null) credit.giveBack(o.getId());
        if (o.getPaymentRef() != null && !PrintOrder.CREDIT_ONLY_PAYMENT.equals(o.getPaymentRef())) {
            try {
                payments.refund(o.getPaymentRef(), reason);
            } catch (RuntimeException e) {
                log.warn("Refund failed for order {}: {}", o.getId(), e.getMessage());
                o.setError("Cancelled, but the refund failed: " + e.getMessage());
                o = orders.save(o);
            }
        }
        return o;
    }

    // ---------------------------------------------------------------- submit

    /** Submits every paid order whose hold has passed. Returns how many it attempted. */
    public int submitDue() {
        int n = 0;
        for (PrintOrder o : orders.findByStatusAndHoldUntilBefore(PrintOrder.ORDERED, Instant.now())) {
            if (o.getSubmittedAt() != null || o.getPaymentRef() == null) continue;
            if (orders.claimForSubmit(o.getId(), Instant.now()) != 1) continue;
            try {
                submit(o.getId());
            } catch (RuntimeException e) {
                log.error("Submitting order {} failed unexpectedly", o.getId(), e);
            }
            n++;
        }
        return n;
    }

    /** Admin retry: clears the error and the claim and makes the order due now. */
    public PrintOrder retrySubmission(String orderId) {
        PrintOrder o = orders.findById(orderId).orElseThrow(() -> OrderException.notFound("Order not found."));
        if (!PrintOrder.ORDERED.equals(o.getStatus())) throw OrderException.conflict("Only an order not yet at a partner can be retried.");
        if (o.getPaymentRef() == null) throw OrderException.conflict("The order has no payment.");
        o.setError(null);
        o.setSubmitAttempts(0);
        o.setSubmittedAt(null);
        o.setHoldUntil(Instant.now().minusSeconds(1));
        return orders.save(o);
    }

    /** Submits an already claimed order, line by line. */
    void submit(String orderId) {
        PrintOrder o = orders.findById(orderId).orElseThrow();
        ShipTo shipTo = readShipTo(o);
        boolean retry = false;
        String error = null;
        for (PrintOrderLine line : lines.findByOrderId(orderId)) {
            if (line.getPartnerRef() != null) continue;
            try {
                submitLine(o, line, shipTo);
            } catch (PrintPartnerException e) {
                error = e.getMessage();
                if (e.retryable()) retry = true;
                else {
                    retry = false;
                    break;
                }
            } catch (OrderException e) {
                error = e.getMessage();
                retry = false;
                break;
            }
        }
        o = orders.findById(orderId).orElseThrow();
        if (error == null) {
            o.setError(null);
        } else if (retry) {
            int attempts = (o.getSubmitAttempts() == null ? 0 : o.getSubmitAttempts()) + 1;
            o.setSubmitAttempts(attempts);
            o.setError("Attempt " + attempts + ": " + error);
            if (attempts < maxAttempts) {
                o.setSubmittedAt(null); // release the claim; due again after the backoff
                o.setHoldUntil(Instant.now().plus(backoff(attempts)));
            }
        } else {
            o.setError(error);
        }
        o.setStatus(rollup(orderId, o.getStatus()));
        orders.save(o);
    }

    private void submitLine(PrintOrder o, PrintOrderLine line, ShipTo shipTo) {
        PrintTemplate template = templates.findById(line.getTemplateId())
            .orElseThrow(() -> new OrderException(500, "Template missing for a line."));
        ClientResource resource = resources.findById(line.getResourceId())
            .orElseThrow(() -> new OrderException(500, "Resource missing for a line."));
        PrintFileLinks links = fileLinks.getIfAvailable();
        if (links == null) throw new OrderException(500, "No print files are available for submission.");
        Map<String, String> files = links.linksFor(resource, template, readOptions(line));
        if (files == null || files.isEmpty()) throw new OrderException(500, "The print files are missing.");

        PartnerOrder sample = new PartnerOrder(o.getId(), null,
            List.of(new PartnerOrderLine(line.getId(), "?", line.getQuantity(), readOptions(line), files)),
            shipTo, o.getCurrency(), null);
        List<PrintPartner> candidates = router.candidates(template, shipTo.country(), sample);
        if (candidates.isEmpty()) throw new OrderException(500, "No partner can make this item for that country.");

        PrintPartnerException last = null;
        for (PrintPartner p : candidates) {
            PartnerVariants.Resolved variant = PartnerVariants.resolve(template, p.partnerId(), readOptions(line), shipTo.country())
                .orElse(null);
            if (variant == null) continue;
            String sku = variant.sku();
            Map<String, String> lineFiles = files;
            Integer pageCount = null;
            if (prepared != null) {
                // A book's cover is sized for its page count by this partner, so files are built per partner.
                Optional<PreparedPrintFiles.Files> built;
                try {
                    built = prepared.prepare(resource, template, p, sku);
                } catch (IllegalArgumentException e) {
                    throw new OrderException(422, e.getMessage());
                }
                if (built.isPresent()) {
                    lineFiles = built.get().links();
                    pageCount = built.get().pageCount();
                }
            }
            PartnerOrder po = new PartnerOrder(o.getId(), o.getIdempotencyKey() + ":" + line.getId(),
                List.of(new PartnerOrderLine(line.getId(), sku, line.getQuantity(), variant.options(), lineFiles, pageCount)),
                shipTo, o.getCurrency(), null);
            try {
                PartnerStatus st = p.submit(po);
                line.setPartnerId(p.partnerId());
                line.setPartnerSku(sku);
                line.setPartnerRef(st.partnerRef());
                applyToLine(line, st);
                if (PrintOrder.ORDERED.equals(line.getStatus())) line.setStatus(PrintOrder.SENT_TO_PARTNER);
                lines.save(line);
                return;
            } catch (PrintPartnerException e) {
                if (e.retryable()) throw e; // the same partner is tried again after the backoff
                last = e;
                log.warn("Partner {} refused order {} line {}: {}", p.partnerId(), o.getId(), line.getId(), e.getMessage());
            }
        }
        throw last != null ? last : new OrderException(500, "No partner could take this item.");
    }

    static Duration backoff(int attempts) {
        long minutes = Math.min(MAX_BACKOFF_MINUTES, 1L << Math.min(attempts, 10));
        return Duration.ofMinutes(minutes);
    }

    // ---------------------------------------------------------------- status

    /** Polls the partner for every order a partner is working on. */
    public int pollStatuses() {
        int n = 0;
        var live = orders.findByStatusIn(List.of(PrintOrder.SENT_TO_PARTNER, PrintOrder.IN_PRODUCTION, PrintOrder.SHIPPED));
        for (PrintOrder o : live) {
            for (PrintOrderLine line : lines.findByOrderId(o.getId())) {
                if (line.getPartnerRef() == null || PrintOrder.DELIVERED.equals(line.getStatus())
                    || PrintOrder.CANCELLED.equals(line.getStatus())) continue;
                PrintPartner p = partner(line.getPartnerId());
                if (p == null || !p.configured()) continue;
                try {
                    applyStatus(p.partnerId(), p.status(line.getPartnerRef()));
                    n++;
                } catch (RuntimeException e) {
                    log.warn("Status poll failed for order {}: {}", o.getId(), e.getMessage());
                }
            }
        }
        return n;
    }

    /** Applies a status from a webhook or a poll to the line it names, then rolls the order up. */
    public void applyStatus(String partnerId, PartnerStatus st) {
        if (st == null || st.partnerRef() == null) return;
        Optional<PrintOrderLine> found = lines.findByPartnerIdAndPartnerRef(partnerId, st.partnerRef());
        if (found.isEmpty()) {
            log.info("Status from {} for unknown reference {}", partnerId, st.partnerRef());
            return;
        }
        PrintOrderLine line = found.get();
        applyToLine(line, st);
        lines.save(line);
        PrintOrder o = orders.findById(line.getOrderId()).orElse(null);
        if (o == null || PrintOrder.CANCELLED.equals(o.getStatus())) return;
        if (st.state() == PartnerStatus.State.FAILED) {
            o.setError("A partner reported a failure: " + (st.message() == null ? "unknown" : st.message()));
        }
        String before = o.getStatus();
        o.setStatus(rollup(o.getId(), before));
        orders.save(o);
        if (!PrintOrder.SHIPPED.equals(before) && PrintOrder.SHIPPED.equals(o.getStatus())) {
            try {
                notifier.shipped(o, readShipTo(o).email());
            } catch (RuntimeException ignored) {
                // an email must never block a status update
            }
        }
    }

    private static void applyToLine(PrintOrderLine line, PartnerStatus st) {
        String next = OrderStatusRollup.lineStatus(st.state());
        if (next != null && (PrintOrder.CANCELLED.equals(next) || OrderStatusRollup.isAhead(next, line.getStatus()))) {
            line.setStatus(next);
        }
        if (st.trackingNumber() != null) line.setTrackingNumber(st.trackingNumber());
        if (st.trackingUrl() != null) line.setTrackingUrl(st.trackingUrl());
        if (st.carrier() != null) line.setCarrier(st.carrier());
    }

    private String rollup(String orderId, String current) {
        List<PrintOrderLine> all = lines.findByOrderId(orderId);
        if (all.isEmpty()) return current;
        return OrderStatusRollup.orderStatus(all.stream().map(PrintOrderLine::getStatus).toList());
    }

    // ---------------------------------------------------------------- reads and helpers

    public List<PrintOrder> listForClient(String clientRef) {
        return orders.findByClientRefOrderByCreatedAtDesc(clientRef);
    }

    public PrintOrder getForClient(String clientRef, String orderId) {
        return orders.findByIdAndClientRef(orderId, clientRef).orElseThrow(() -> OrderException.notFound("Order not found."));
    }

    public List<PrintOrderLine> linesOf(String orderId) {
        return lines.findByOrderId(orderId);
    }

    /** Fresh quotes for each line of a past order, so the client can order again at today's price. */
    public List<Quote> reorderQuotes(String clientRef, String orderId) {
        PrintOrder o = getForClient(clientRef, orderId);
        String country = readShipTo(o).country();
        List<Quote> quotes = new ArrayList<>();
        for (PrintOrderLine line : lines.findByOrderId(orderId)) {
            ClientResource r = resources.findByIdAndClientRef(line.getResourceId(), clientRef)
                .orElseThrow(() -> OrderException.conflict("An item from this order no longer exists."));
            requireApproved(r);
            try {
                quotes.add(pricing.quote(r, line.getQuantity(), country));
            } catch (IllegalArgumentException e) {
                throw OrderException.conflict("An item from this order can no longer be ordered.");
            }
        }
        return quotes;
    }

    private PrintPartner partner(String partnerId) {
        if (partnerId == null) return null;
        return partners.stream().filter(p -> p.partnerId().equals(partnerId)).findFirst().orElse(null);
    }

    private static long cents(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    private static ShipTo toShipTo(ShippingAddress a) {
        return new ShipTo(a.getName(), a.getCompany(), a.getLine1(), a.getLine2(), a.getCity(), a.getRegion(),
            a.getPostalCode(), a.getCountry(), a.getEmail(), a.getPhone());
    }

    private static String writeJson(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static ShipTo readShipTo(PrintOrder o) {
        try {
            return JSON.readValue(o.getShipToJson(), ShipTo.class);
        } catch (Exception e) {
            throw new OrderException(500, "The order's address could not be read.");
        }
    }

    private static Map<String, String> readOptions(PrintOrderLine line) {
        if (line.getOptionsJson() == null || line.getOptionsJson().isBlank()) return Map.of();
        try {
            Map<String, Object> raw = JSON.readValue(line.getOptionsJson(), new TypeReference<Map<String, Object>>() {});
            Map<String, String> out = new HashMap<>();
            // DEFERRED: translate the client's option keys to each partner's own attribute keys.
            raw.forEach((k, v) -> {
                if (v != null && !(v instanceof Map) && !(v instanceof List)) out.put(k, String.valueOf(v));
            });
            return out;
        } catch (Exception e) {
            return Map.of();
        }
    }
}
