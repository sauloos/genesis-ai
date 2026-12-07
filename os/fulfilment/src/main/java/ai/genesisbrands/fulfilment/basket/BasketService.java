package ai.genesisbrands.fulfilment.basket;

import ai.genesisbrands.fulfilment.Basket;
import ai.genesisbrands.fulfilment.BasketLine;
import ai.genesisbrands.fulfilment.BasketLineRepository;
import ai.genesisbrands.fulfilment.BasketQuote;
import ai.genesisbrands.fulfilment.BasketQuoteRepository;
import ai.genesisbrands.fulfilment.BasketRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Estimate;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PricingService.QuoteLine;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ShippingAddress;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.fulfilment.WorkspaceScope;
import ai.genesisbrands.fulfilment.credit.PrintCreditService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.products.ProductService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.ClientWorkspaceProvider.Space;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The shopping basket for print products: one per client and brand (the workspace the client has
 * open, resolved here from the client id; never from the request). Plans and packages have their
 * own checkout and never come here.
 * <p>
 * A basket stores no prices. Every view prices each line live through {@link PricingService}
 * (nothing is kept), the checkout quote prices the active lines together and keeps a snapshot for
 * the quote's time to live, and checkout prices them again and refuses a basket or price that
 * moved. Kit free units and print credit work exactly as on a single order: the kit's free units
 * go to the first active line of the product, and credit is spent at checkout by
 * {@link PrintOrderService} against the order total. One checkout is one payment and one
 * {@link PrintOrder} with a line per basket line; the lines then leave the basket, and saved for
 * later lines stay.
 * <p>
 * Money is in major units (decimal amounts such as {@code 12.50}, scale 2) in the basket's
 * currency, as every other fulfilment API.
 */
@Service
public class BasketService {

    static final ObjectMapper JSON = new ObjectMapper();
    static final int MAX_QUANTITY = 100_000;

    public static final String APPROVED = "APPROVED";
    public static final String NEEDS_APPROVAL = "NEEDS_APPROVAL";

    static final String DESIGN_CHANGED = "Design changed since you added it";
    static final String APPROVE_FIRST = "Approve the proof before checkout";
    static final String RETIRED = "This product was retired. Restore it to order it.";
    static final String GONE = "This product is no longer available";
    static final String CANNOT_PRINT = "This product can't be printed right now.";

    public static final String PAID_BY_CREDIT = "PAID_BY_CREDIT";
    public static final String SAVED_CARD = "SAVED_CARD";

    // ------------------------------------------------------------------ API shapes

    public record Counts(int active, int saved) {}

    public record Blocker(String lineId, String message) {}

    public record LineView(String id, String resourceId, String title, String optionsSummary, int quantity,
                           int minQuantity, String thumbnailUrl, String parcelKey, String parcelLabel, String etaLabel,
                           BigDecimal unitPrice, BigDecimal lineTotal, int freeQty, BigDecimal freeAmount,
                           BigDecimal creditCovered, String proof, String proofReason, boolean savedForLater) {}

    public record BasketView(String id, String brandRef, String currency, List<LineView> lines, Counts counts,
                             BigDecimal subtotal, boolean canCheckout, List<Blocker> blockers) {}

    public record ParcelView(String key, String label, List<String> lineIds, BigDecimal shipping, String etaLabel) {}

    public record QuoteLineView(String lineId, String title, int quantity, BigDecimal unitPrice, BigDecimal lineTotal,
                                int freeQty, BigDecimal freeAmount, BigDecimal creditAmount) {}

    /**
     * {@code total} is what is due after print credit ({@code discounts}); {@code orderTotal} is the
     * order's total before credit, which a connector key's spending cap counts. {@code blockers}
     * lists lines that must be sorted before checkout (an extra field, empty when none).
     */
    public record CheckoutQuote(String quoteId, Instant expiresAt, String currency, List<ParcelView> parcels,
                                List<QuoteLineView> lines, BigDecimal subtotal, BigDecimal discounts, BigDecimal shipping,
                                BigDecimal tax, BigDecimal total, BigDecimal orderTotal, List<Blocker> blockers) {}

    /** {@code mode} is {@link #PAID_BY_CREDIT} or {@link #SAVED_CARD}; there is no client-secret flow, so {@code clientSecret} is always null. */
    public record Payment(String mode, String clientSecret) {}

    public record CheckoutResult(String orderId, String status, Payment payment, Instant holdUntil, BigDecimal total,
                                 BigDecimal creditApplied, String currency) {}

    /** One line of a kept checkout quote (server-side only: {@code parcelRef} names the maker). */
    public record QuotedLine(String lineId, String resourceId, int quantity, String optionsJson, String orderOptionsJson,
                             BigDecimal unitPrice, BigDecimal lineTotal, int freeUnits, BigDecimal shipping, BigDecimal tax,
                             String parcelRef, Integer minDays, Integer maxDays) {}

    // ------------------------------------------------------------------ wiring

    private final BasketRepository baskets;
    private final BasketLineRepository lines;
    private final BasketQuoteRepository quotes;
    private final ClientResourceRepository resources;
    private final PrintTemplateRepository templates;
    private final ShippingAddressRepository addresses;
    private final PricingService pricing;
    private final ResourceService resourceService;
    private final PrintOrderService orders;
    private final WorkspaceScope workspaces;
    private final ObjectProvider<ProductService> products;
    private final ObjectProvider<PrintCreditService> credit;
    private final ConcurrentHashMap<String, Object> checkoutLocks = new ConcurrentHashMap<>();

    public BasketService(BasketRepository baskets, BasketLineRepository lines, BasketQuoteRepository quotes,
                         ClientResourceRepository resources, PrintTemplateRepository templates,
                         ShippingAddressRepository addresses, PricingService pricing, ResourceService resourceService,
                         PrintOrderService orders, WorkspaceScope workspaces, ObjectProvider<ProductService> products,
                         ObjectProvider<PrintCreditService> credit) {
        this.baskets = baskets;
        this.lines = lines;
        this.quotes = quotes;
        this.resources = resources;
        this.templates = templates;
        this.addresses = addresses;
        this.pricing = pricing;
        this.resourceService = resourceService;
        this.orders = orders;
        this.workspaces = workspaces;
        this.products = products;
        this.credit = credit;
    }

    // ------------------------------------------------------------------ basket operations

    /** The client's basket for the brand they have open, priced now. */
    public BasketView view(String clientRef) {
        Scope s = scope(clientRef);
        return render(s, basket(s));
    }

    /**
     * Adds a product. The same product with the same picks adds to that line's quantity.
     *
     * @param quantity null means the product's smallest quantity
     * @param options  the line's own picks: {@code size}, {@code colour} (one the product was
     *                 approved on) and {@code rush}; anything that changes the design is refused
     */
    public BasketView add(String clientRef, String resourceId, Integer quantity, Map<String, Object> options) {
        Scope s = scope(clientRef);
        ClientResource r = ownedInBrand(s, resourceId);
        PrintTemplate t = templates.findById(r.getTemplateId())
            .orElseThrow(() -> OrderException.notFound("Product not found."));
        if (t.isDigitalOnly()) throw OrderException.invalid("This product is digital only, so it can't be printed.");
        if (r.getRetiredAt() != null) throw OrderException.conflict(RETIRED);
        String opts = writeJson(resourceService.lineOptions(r, options));
        int min = minQuantity(t);
        int qty = quantity == null ? min : quantity;
        checkQuantity(qty, min);

        Basket b = basket(s);
        Instant approvedAt = PrintOrderService.proofApproved(r) ? r.getProofApprovedAt() : null;
        Optional<BasketLine> same = lines.findByBasketIdOrderByCreatedAtAsc(b.getId()).stream()
            .filter(l -> !l.isSavedForLater() && l.getResourceId().equals(r.getId()) && opts.equals(norm(l.getOptionsJson())))
            .findFirst();
        if (same.isPresent()) {
            BasketLine l = same.get();
            checkQuantity(l.getQuantity() + qty, min);
            l.setQuantity(l.getQuantity() + qty);
            if (approvedAt != null) l.setProofApprovedAtAdded(approvedAt);
            lines.save(l);
        } else {
            BasketLine l = new BasketLine();
            l.setBasketId(b.getId());
            l.setResourceId(r.getId());
            l.setQuantity(qty);
            l.setOptionsJson(opts);
            l.setProofApprovedAtAdded(approvedAt);
            lines.save(l);
        }
        touch(b);
        return render(s, b);
    }

    /**
     * Changes a line's quantity, or moves it to saved for later and back. A line moved next to a
     * line with the same product and picks joins it.
     */
    public BasketView update(String clientRef, String lineId, Integer quantity, Boolean savedForLater) {
        Scope s = scope(clientRef);
        Basket b = basket(s);
        BasketLine line = line(b, lineId);
        if (quantity != null) {
            int min = resources.findByIdAndClientRef(line.getResourceId(), s.clientRef)
                .flatMap(r -> templates.findById(r.getTemplateId())).map(BasketService::minQuantity).orElse(1);
            checkQuantity(quantity, min);
            line.setQuantity(quantity);
        }
        if (savedForLater != null && savedForLater != line.isSavedForLater()) {
            line.setSavedForLater(savedForLater);
            String opts = norm(line.getOptionsJson());
            Optional<BasketLine> twin = lines.findByBasketIdOrderByCreatedAtAsc(b.getId()).stream()
                .filter(l -> !l.getId().equals(line.getId()) && l.isSavedForLater() == savedForLater
                    && l.getResourceId().equals(line.getResourceId()) && opts.equals(norm(l.getOptionsJson())))
                .findFirst();
            if (twin.isPresent()) {
                BasketLine into = twin.get();
                into.setQuantity(Math.min(MAX_QUANTITY, into.getQuantity() + line.getQuantity()));
                lines.save(into);
                lines.delete(line);
                touch(b);
                return render(s, b);
            }
        }
        lines.save(line);
        touch(b);
        return render(s, b);
    }

    public BasketView remove(String clientRef, String lineId) {
        Scope s = scope(clientRef);
        Basket b = basket(s);
        lines.delete(line(b, lineId));
        touch(b);
        return render(s, b);
    }

    // ------------------------------------------------------------------ checkout

    /**
     * Prices every active line for delivery to one of the client's addresses, as one quote that is
     * honoured until it expires. Lines that need a proof approval are listed in {@code blockers};
     * checkout refuses them, the quote still shows the price.
     */
    public CheckoutQuote quote(String clientRef, String shippingAddressId) {
        Scope s = scope(clientRef);
        Basket b = basket(s);
        ShippingAddress address = address(s.clientRef, shippingAddressId);
        List<BasketLine> active = active(b);
        if (active.isEmpty()) throw OrderException.invalid("Your basket is empty.");
        String country = country(address);
        Priced p = price(s, b, active, country);
        List<Blocker> cannotPrint = p.blockers.stream().filter(x -> CANNOT_PRINT.equals(x.message())).toList();
        if (!cannotPrint.isEmpty()) {
            throw new BasketException(409, "Some items can't be printed right now. Remove them or try again.", cannotPrint);
        }

        BasketQuote bq = new BasketQuote();
        bq.setBasketId(b.getId());
        bq.setClientRef(s.clientRef);
        bq.setShippingAddressId(address.getId());
        bq.setCountry(country);
        bq.setCurrency(p.currency);
        List<QuotedLine> snapshot = new ArrayList<>();
        Instant expires = null;
        for (PricedLine pl : p.lines) {
            Quote q = pl.estimate.quote();
            QuoteLine ql = q.lines().get(0);
            snapshot.add(new QuotedLine(pl.line.getId(), pl.line.getResourceId(), pl.line.getQuantity(),
                norm(pl.line.getOptionsJson()), pl.orderOptionsJson, ql.unitPrice(), ql.lineTotal(), ql.freeUnits(),
                q.shipping(), q.tax(), pl.estimate.parcelRef(), pl.estimate.minDays(), pl.estimate.maxDays()));
            if (q.expiresAt() != null && (expires == null || q.expiresAt().isBefore(expires))) expires = q.expiresAt();
        }
        bq.setLinesJson(writeJson(snapshot));
        bq.setSubtotal(p.subtotal);
        bq.setShipping(p.shipping);
        bq.setTax(p.tax);
        bq.setOrderTotal(p.orderTotal());
        bq.setExpiresAt(expires == null ? Instant.now().plusSeconds(30 * 60) : expires);
        bq = quotes.save(bq);

        List<QuoteLineView> qLines = new ArrayList<>();
        for (PricedLine pl : p.lines) {
            QuoteLine ql = pl.estimate.quote().lines().get(0);
            qLines.add(new QuoteLineView(pl.line.getId(), pl.title, pl.line.getQuantity(), ql.unitPrice(), ql.lineTotal(),
                ql.freeUnits(), freeAmount(ql), p.creditByLine.getOrDefault(pl.line.getId(), BigDecimal.ZERO)));
        }
        return new CheckoutQuote(bq.getId(), bq.getExpiresAt(), p.currency, p.parcelViews(), qLines, p.subtotal,
            p.credit, p.shipping, p.tax, p.orderTotal().subtract(p.credit), p.orderTotal(), p.blockers);
    }

    /** {@link #checkout(String, String, String, String, String, String, Consumer)} for the signed-in client. */
    public CheckoutResult checkout(String clientRef, String quoteId, String idempotencyKey, String shippingAddressId) {
        return checkout(clientRef, quoteId, idempotencyKey, shippingAddressId, null, null, null);
    }

    /**
     * Checks out the active lines of a checkout quote: one payment, one order. 409 when a line needs
     * a proof approval (with {@code blockers}), when the quote expired or was used, or when the
     * basket or its prices changed since the quote. Repeating a call with the same idempotency key
     * returns the first order.
     *
     * @param beforePlacing run with the order's quote just before it is placed (a connector key's
     *                      spending cap); may throw to refuse
     */
    public CheckoutResult checkout(String clientRef, String quoteId, String idempotencyKey, String shippingAddressId,
                                   String connectorKeyId, String connectorKeyLabel, Consumer<Quote> beforePlacing) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw OrderException.invalid("An idempotency key is required.");
        Optional<PrintOrder> replay = orders.replayOf(clientRef, idempotencyKey);
        if (replay.isPresent()) return result(replay.get());
        if (quoteId == null || quoteId.isBlank()) throw OrderException.invalid("A quote is required.");
        Scope s = scope(clientRef);
        Basket b = basket(s);
        synchronized (checkoutLocks.computeIfAbsent(b.getId(), k -> new Object())) {
            replay = orders.replayOf(clientRef, idempotencyKey);
            if (replay.isPresent()) return result(replay.get());
            BasketQuote bq = quotes.findByIdAndBasketId(quoteId, b.getId())
                .orElseThrow(() -> OrderException.notFound("That quote is no longer available."));
            if (bq.getOrderId() != null) throw OrderException.conflict("That quote was already used. Please get a new price.");
            if (bq.getExpiresAt() == null || !bq.getExpiresAt().isAfter(Instant.now())) {
                throw OrderException.conflict("That quote has expired. Please get a new price.");
            }
            if (shippingAddressId != null && !shippingAddressId.isBlank() && !shippingAddressId.equals(bq.getShippingAddressId())) {
                throw OrderException.conflict("The shipping address changed. Please get a new price.");
            }
            List<QuotedLine> quoted = readQuoted(bq.getLinesJson());
            List<BasketLine> active = active(b);
            Priced now = price(s, b, active, bq.getCountry());
            if (!now.blockers.isEmpty()) {
                boolean proofs = now.blockers.stream().anyMatch(x -> !CANNOT_PRINT.equals(x.message()));
                throw new BasketException(409, proofs ? "Some items need an approved proof before checkout."
                    : "Some items can't be printed right now.", now.blockers);
            }
            if (!fingerprint(active).equals(fingerprintOf(quoted))) {
                throw OrderException.conflict("Your basket changed since this price. Please get a new price.");
            }
            Map<String, PricedLine> byId = new LinkedHashMap<>();
            for (PricedLine pl : now.lines) byId.put(pl.line.getId(), pl);
            List<QuoteLine> qLines = new ArrayList<>();
            List<String> options = new ArrayList<>();
            for (QuotedLine ql : quoted) {
                PricedLine pl = byId.get(ql.lineId());
                if (pl == null || !samePrice(ql, pl.estimate) || !Objects.equals(bq.getCurrency(), pl.estimate.quote().currency())) {
                    throw OrderException.conflict("Prices changed since this quote. Please get a new price.");
                }
                qLines.add(new QuoteLine(ql.resourceId(), ql.quantity(), ql.unitPrice(), ql.lineTotal(), ql.freeUnits()));
                options.add(ql.orderOptionsJson());
            }
            Quote combined = new Quote(bq.getId(), bq.getExpiresAt(), qLines, bq.getShipping(), bq.getTax(),
                bq.getOrderTotal(), bq.getCurrency());
            if (beforePlacing != null) beforePlacing.accept(combined);
            PrintOrder order = orders.placeQuoted(s.clientRef, combined, options, idempotencyKey, bq.getShippingAddressId(),
                connectorKeyId, connectorKeyLabel);
            bq.setOrderId(order.getId());
            quotes.save(bq);
            Set<String> done = new HashSet<>();
            for (QuotedLine ql : quoted) done.add(ql.lineId());
            for (BasketLine l : active) if (done.contains(l.getId())) lines.delete(l);
            touch(b);
            return result(order);
        }
    }

    static CheckoutResult result(PrintOrder o) {
        String mode = PrintOrder.CREDIT_ONLY_PAYMENT.equals(o.getPaymentRef()) ? PAID_BY_CREDIT : SAVED_CARD;
        return new CheckoutResult(o.getId(), o.getStatus(), new Payment(mode, null), o.getHoldUntil(), o.getTotal(),
            o.getCreditApplied(), o.getCurrency());
    }

    private static boolean samePrice(QuotedLine ql, Estimate e) {
        QuoteLine now = e.quote().lines().get(0);
        return eq(ql.unitPrice(), now.unitPrice()) && eq(ql.lineTotal(), now.lineTotal()) && ql.freeUnits() == now.freeUnits()
            && eq(ql.shipping(), e.quote().shipping()) && eq(ql.tax(), e.quote().tax());
    }

    private static boolean eq(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) return a == b;
        return a.compareTo(b) == 0;
    }

    private static Set<String> fingerprint(List<BasketLine> active) {
        Set<String> out = new HashSet<>();
        for (BasketLine l : active) out.add(l.getId() + "|" + l.getQuantity() + "|" + norm(l.getOptionsJson()));
        return out;
    }

    private static Set<String> fingerprintOf(List<QuotedLine> quoted) {
        Set<String> out = new HashSet<>();
        for (QuotedLine q : quoted) out.add(q.lineId() + "|" + q.quantity() + "|" + norm(q.optionsJson()));
        return out;
    }

    // ------------------------------------------------------------------ pricing

    /** A line priced now: its product (null when gone), proof state, and the estimate (null when it could not be priced). */
    private record PricedLine(BasketLine line, ClientResource resource, PrintTemplate template, String title,
                              String thumbnailUrl, String optionsSummary, int minQuantity, String orderOptionsJson,
                              Estimate estimate, boolean approved, String proofReason) {}

    private final class Priced {
        final List<PricedLine> lines = new ArrayList<>();
        final List<PricedLine> all = new ArrayList<>();
        final List<Blocker> blockers = new ArrayList<>();
        final Map<String, String> parcelKeyOf = new LinkedHashMap<>();
        final Map<String, List<PricedLine>> parcels = new LinkedHashMap<>();
        final Map<String, BigDecimal> creditByLine = new LinkedHashMap<>();
        String currency;
        BigDecimal subtotal = BigDecimal.ZERO.setScale(2);
        BigDecimal shipping = BigDecimal.ZERO.setScale(2);
        BigDecimal tax = BigDecimal.ZERO.setScale(2);
        BigDecimal credit = BigDecimal.ZERO.setScale(2);

        BigDecimal orderTotal() {
            return subtotal.add(shipping).add(tax);
        }

        String parcelKey(String ref) {
            return parcelKeyOf.get(ref);
        }

        String parcelLabel(String key) {
            List<String> keys = new ArrayList<>(parcels.keySet());
            int i = keys.indexOf(key);
            if (i < 0) return null;
            return keys.size() == 1 ? "One parcel" : "Parcel " + (i + 1) + " of " + keys.size();
        }

        String eta(String key) {
            Integer min = null;
            Integer max = null;
            for (PricedLine pl : parcels.getOrDefault(key, List.of())) {
                Integer lo = pl.estimate.minDays();
                Integer hi = pl.estimate.maxDays();
                if (lo == null && hi == null) return null;
                if (lo == null) lo = hi;
                if (hi == null) hi = lo;
                min = min == null ? lo : Math.max(min, lo);
                max = max == null ? hi : Math.max(max, hi);
            }
            if (min == null) return null;
            return min.equals(max) ? "Arrives in " + min + " days" : "Arrives in " + min + "–" + max + " days";
        }

        List<ParcelView> parcelViews() {
            List<ParcelView> out = new ArrayList<>();
            for (var e : parcels.entrySet()) {
                BigDecimal ship = BigDecimal.ZERO.setScale(2);
                List<String> ids = new ArrayList<>();
                for (PricedLine pl : e.getValue()) {
                    ids.add(pl.line.getId());
                    ship = ship.add(nz(pl.estimate.quote().shipping()));
                }
                out.add(new ParcelView(e.getKey(), parcelLabel(e.getKey()), ids, ship, eta(e.getKey())));
            }
            return out;
        }
    }

    /**
     * Prices lines for a country. Active lines are priced with the kit perk on the first line of each
     * product, grouped into parcels by maker, and given a share of the client's print credit (lines
     * first, then shipping and tax: a preview of what checkout spends). Saved lines are priced without
     * the perk, for display only.
     */
    private Priced price(Scope s, Basket b, List<BasketLine> list, String country) {
        Priced p = new Priced();
        Set<String> perkGiven = new HashSet<>();
        for (BasketLine l : list) {
            PricedLine pl = priceLine(s, l, country, !l.isSavedForLater() && perkGiven.add(l.getResourceId()));
            p.all.add(pl);
            if (l.isSavedForLater()) continue;
            if (!pl.approved) p.blockers.add(new Blocker(l.getId(), pl.proofReason));
            else if (pl.estimate == null) p.blockers.add(new Blocker(l.getId(), CANNOT_PRINT));
            if (pl.estimate == null) continue;
            Quote q = pl.estimate.quote();
            if (p.currency == null) p.currency = q.currency();
            p.lines.add(pl);
            p.subtotal = p.subtotal.add(nz(q.lines().get(0).lineTotal()));
            p.shipping = p.shipping.add(nz(q.shipping()));
            p.tax = p.tax.add(nz(q.tax()));
            String ref = pl.estimate.parcelRef() == null ? "standard" : pl.estimate.parcelRef();
            String key = p.parcelKeyOf.computeIfAbsent(ref, r -> parcelKey(b.getId(), r));
            p.parcels.computeIfAbsent(key, k -> new ArrayList<>()).add(pl);
        }
        if (p.currency == null) {
            p.currency = p.all.stream().filter(x -> x.estimate != null).map(x -> x.estimate.quote().currency())
                .findFirst().orElse(null);
        }
        BigDecimal balance = creditBalance(s.clientRef, p.currency);
        BigDecimal left = balance.min(p.orderTotal()).max(BigDecimal.ZERO);
        p.credit = left.setScale(2, RoundingMode.HALF_UP);
        for (PricedLine pl : p.lines) {
            BigDecimal lt = nz(pl.estimate.quote().lines().get(0).lineTotal());
            BigDecimal share = left.min(lt);
            p.creditByLine.put(pl.line.getId(), share.setScale(2, RoundingMode.HALF_UP));
            left = left.subtract(share);
        }
        return p;
    }

    private PricedLine priceLine(Scope s, BasketLine l, String country, boolean kitPerk) {
        ClientResource r = resources.findByIdAndClientRef(l.getResourceId(), s.clientRef).orElse(null);
        if (r == null) {
            return new PricedLine(l, null, null, "Product", null, summary(readMap(l.getOptionsJson())), 1, null, null, false, GONE);
        }
        PrintTemplate t = templates.findById(r.getTemplateId()).orElse(null);
        Map<String, Object> own = readMap(l.getOptionsJson());
        Map<String, Object> merged = new LinkedHashMap<>(resourceService.optionsOf(r));
        merged.putAll(own);
        String orderOptions = writeJson(merged);

        boolean approved = r.getRetiredAt() == null && PrintOrderService.proofApproved(r);
        String reason = null;
        if (r.getRetiredAt() != null) reason = RETIRED;
        else if (!approved) reason = l.getProofApprovedAtAdded() != null ? DESIGN_CHANGED : APPROVE_FIRST;

        String title = r.getName() != null && !r.getName().isBlank() ? r.getName() : (t == null ? "Product" : t.getName());
        String thumb = null;
        ProductService ps = products == null ? null : products.getIfAvailable();
        if (ps != null) {
            try {
                ProductService.Product view = ps.get(s.clientRef, r.getId());
                if (view.name() != null && !view.name().isBlank()) title = view.name();
                thumb = view.previewUrl();
            } catch (RuntimeException ignored) {
                // the line still shows, without its picture
            }
        }

        Estimate est = null;
        if (t != null && !t.isDigitalOnly()) {
            ClientResource priced = copyWithOptions(r, orderOptions);
            try {
                est = pricing.estimate(priced, l.getQuantity(), country, false, kitPerk);
            } catch (IllegalArgumentException e) {
                est = null;
            }
        }
        return new PricedLine(l, r, t, title, thumb, summary(own), t == null ? 1 : minQuantity(t), orderOptions, est,
            approved, reason);
    }

    private static ClientResource copyWithOptions(ClientResource r, String optionsJson) {
        ClientResource c = new ClientResource();
        c.setId(r.getId());
        c.setClientRef(r.getClientRef());
        c.setAssetId(r.getAssetId());
        c.setTemplateId(r.getTemplateId());
        c.setOptionsJson(optionsJson);
        c.setStatus(r.getStatus());
        c.setName(r.getName());
        c.setWorkspaceId(r.getWorkspaceId());
        c.setProofApprovedAt(r.getProofApprovedAt());
        c.setRetiredAt(r.getRetiredAt());
        c.setCreatedAt(r.getCreatedAt());
        return c;
    }

    private BigDecimal creditBalance(String clientRef, String currency) {
        PrintCreditService c = credit == null ? null : credit.getIfAvailable();
        if (c == null || currency == null) return BigDecimal.ZERO;
        try {
            BigDecimal amount = c.balance(clientRef, currency).amount();
            return amount == null ? BigDecimal.ZERO : amount;
        } catch (RuntimeException e) {
            return BigDecimal.ZERO;
        }
    }

    private BasketView render(Scope s, Basket b) {
        List<BasketLine> all = lines.findByBasketIdOrderByCreatedAtAsc(b.getId());
        String country = addresses.findByClientRefOrderByCreatedAtAsc(s.clientRef).stream()
            .filter(ShippingAddress::isDefaultAddress).map(BasketService::country).findFirst().orElse("US");
        // Active lines first, so the kit perk goes to an active line of the product.
        List<BasketLine> ordered = new ArrayList<>(all.stream().filter(l -> !l.isSavedForLater()).toList());
        ordered.addAll(all.stream().filter(BasketLine::isSavedForLater).toList());
        Priced p = price(s, b, ordered, country);
        Map<String, PricedLine> byId = new LinkedHashMap<>();
        for (PricedLine pl : p.all) byId.put(pl.line.getId(), pl);

        List<LineView> views = new ArrayList<>();
        int active = 0;
        int saved = 0;
        for (BasketLine l : all) {
            PricedLine pl = byId.get(l.getId());
            if (l.isSavedForLater()) saved++;
            else active++;
            QuoteLine ql = pl.estimate == null ? null : pl.estimate.quote().lines().get(0);
            String key = null;
            String label = null;
            String eta = null;
            if (!l.isSavedForLater() && pl.estimate != null) {
                key = p.parcelKey(pl.estimate.parcelRef() == null ? "standard" : pl.estimate.parcelRef());
                label = p.parcelLabel(key);
                eta = p.eta(key);
            }
            views.add(new LineView(l.getId(), l.getResourceId(), pl.title, pl.optionsSummary, l.getQuantity(), pl.minQuantity,
                pl.thumbnailUrl, key, label, eta,
                ql == null ? null : ql.unitPrice(), ql == null ? null : ql.lineTotal(), ql == null ? 0 : ql.freeUnits(),
                ql == null ? null : freeAmount(ql),
                p.creditByLine.getOrDefault(l.getId(), BigDecimal.ZERO.setScale(2)),
                pl.approved ? APPROVED : NEEDS_APPROVAL, pl.approved ? null : pl.proofReason, l.isSavedForLater()));
        }
        boolean canCheckout = active > 0 && p.blockers.isEmpty();
        return new BasketView(b.getId(), Basket.NO_BRAND.equals(b.getBrandRef()) ? null : b.getBrandRef(), p.currency,
            views, new Counts(active, saved), p.subtotal, canCheckout, List.copyOf(p.blockers));
    }

    private static BigDecimal freeAmount(QuoteLine ql) {
        if (ql.unitPrice() == null) return null;
        return ql.unitPrice().multiply(BigDecimal.valueOf(ql.freeUnits())).setScale(2, RoundingMode.HALF_UP);
    }

    // ------------------------------------------------------------------ scope and lookups

    /** The client and the brand they have open, both resolved here. */
    private record Scope(String clientRef, String brand, List<Space> spaces) {}

    private Scope scope(String clientRef) {
        if (clientRef == null || clientRef.isBlank()) throw new OrderException(401, "Please sign in.");
        List<Space> spaces = workspaces.spaces(clientRef);
        String brand = WorkspaceScope.activeId(spaces);
        return new Scope(clientRef, brand == null ? Basket.NO_BRAND : brand, spaces);
    }

    private Basket basket(Scope s) {
        Optional<Basket> found = baskets.findByClientRefAndBrandRef(s.clientRef, s.brand);
        if (found.isPresent()) return found.get();
        Basket b = new Basket();
        b.setClientRef(s.clientRef);
        b.setBrandRef(s.brand);
        try {
            return baskets.saveAndFlush(b);
        } catch (DataIntegrityViolationException race) {
            return baskets.findByClientRefAndBrandRef(s.clientRef, s.brand).orElseThrow(() -> race);
        }
    }

    private void touch(Basket b) {
        b.setUpdatedAt(Instant.now());
        baskets.save(b);
    }

    /** The client's own product in the brand they have open; anything else is a 404. */
    private ClientResource ownedInBrand(Scope s, String resourceId) {
        ClientResource r = resources.findByIdAndClientRef(resourceId == null ? "" : resourceId, s.clientRef)
            .orElseThrow(() -> OrderException.notFound("Product not found."));
        if (!s.spaces.isEmpty()) {
            String ws = r.getWorkspaceId() != null ? r.getWorkspaceId() : WorkspaceScope.inferFor(r.getCreatedAt(), s.spaces);
            if (!s.brand.equals(ws)) throw OrderException.notFound("Product not found.");
        }
        return r;
    }

    private BasketLine line(Basket b, String lineId) {
        return lines.findByIdAndBasketId(lineId == null ? "" : lineId, b.getId())
            .orElseThrow(() -> OrderException.notFound("That item is not in your basket."));
    }

    private List<BasketLine> active(Basket b) {
        return lines.findByBasketIdOrderByCreatedAtAsc(b.getId()).stream().filter(l -> !l.isSavedForLater()).toList();
    }

    private ShippingAddress address(String clientRef, String id) {
        return addresses.findByIdAndClientRef(id == null ? "" : id, clientRef)
            .orElseThrow(() -> OrderException.invalid("Choose a shipping address."));
    }

    private static String country(ShippingAddress a) {
        String c = a.getCountry();
        return c != null && c.trim().length() == 2 ? c.trim().toUpperCase() : "US";
    }

    // ------------------------------------------------------------------ helpers

    /** The product's smallest quantity: the first of its template's {@code quantityTiers}, else 1. */
    static int minQuantity(PrintTemplate t) {
        try {
            if (t.getOptionsSchemaJson() == null || t.getOptionsSchemaJson().isBlank()) return 1;
            JsonNode tiers = JSON.readTree(t.getOptionsSchemaJson()).path("quantityTiers");
            if (tiers.isArray() && !tiers.isEmpty() && tiers.get(0).isInt() && tiers.get(0).asInt() >= 1) {
                return tiers.get(0).asInt();
            }
        } catch (Exception ignored) {
            // a broken schema falls back to one
        }
        return 1;
    }

    private static void checkQuantity(int qty, int min) {
        if (qty < min) throw OrderException.invalid(min == 1 ? "Quantity must be at least 1." : "The smallest quantity is " + min + ".");
        if (qty > MAX_QUANTITY) throw OrderException.invalid("The largest quantity is " + MAX_QUANTITY + ".");
    }

    /** A parcel's key: opaque, stable within the basket, and never the maker's name. */
    static String parcelKey(String basketId, String ref) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest((basketId + ":" + ref).getBytes(StandardCharsets.UTF_8));
            return "p-" + HexFormat.of().formatHex(h).substring(0, 10);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String summary(Map<String, Object> own) {
        List<String> parts = new ArrayList<>();
        Object size = own.get("size");
        Object colour = own.get("colour");
        if (size != null && !String.valueOf(size).isBlank()) parts.add("Size " + size);
        if (colour != null && !String.valueOf(colour).isBlank()) parts.add(capitalise(String.valueOf(colour)));
        if (Boolean.parseBoolean(String.valueOf(own.get("rush")))) parts.add("Rush delivery");
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    private static String capitalise(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    /** Sorted JSON for options, so the same picks always compare equal. */
    static String norm(String json) {
        return writeJson(new TreeMap<>(readMap(json)));
    }

    static Map<String, Object> readMap(String json) {
        try {
            if (json == null || json.isBlank()) return new LinkedHashMap<>();
            return JSON.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    static String writeJson(Object o) {
        try {
            if (o instanceof Map<?, ?> m && !(o instanceof TreeMap<?, ?>)) o = new TreeMap<>(m);
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<QuotedLine> readQuoted(String json) {
        try {
            return JSON.readValue(json == null ? "[]" : json, new TypeReference<List<QuotedLine>>() {});
        } catch (Exception e) {
            throw OrderException.conflict("That quote can't be used. Please get a new price.");
        }
    }
}
