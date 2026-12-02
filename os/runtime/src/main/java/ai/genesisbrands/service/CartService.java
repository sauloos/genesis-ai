package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowSession;
import ai.genesisbrands.model.Product;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.repository.ProductOptionRepository;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A FlowSession's shopping cart — one line item per ProductOptionsWidget selection,
 * keyed by widgetId so re-selecting on one widget replaces only its own line rather
 * than accumulating duplicates. Stored as a single "cart" array under
 * FlowSession.contextJson. Shared by ProductSelectionController (writes one item at a
 * time as the visitor picks tiers) and PaymentController (reads the whole cart to
 * render a summary and charge the total) so the JSON-context plumbing lives in one place.
 *
 * <p><b>The server sets every price.</b> An item is priced from the catalogue for the signed-in
 * client (through the {@link ClientGrantsProvider} SPI), never from what a browser sends:
 * <ul>
 *   <li><b>Upgrade at the difference.</b> A one-time option of a product whose cheaper one-time
 *       option the client already owns costs the list-price difference. An option the client
 *       owns, or one cheaper than an option they own, is refused.</li>
 *   <li><b>A plan's first charge waits for the honeymoon.</b> A recurring option bought with a
 *       one-time option that has a honeymoon (or while an owned package's honeymoon is still
 *       running) gets the honeymoon's remaining days as a free trial.</li>
 * </ul>
 * {@link #priced} re-prices the whole cart, so checkout always charges today's prices.
 */
@Service
@RequiredArgsConstructor
public class CartService {

    private static final String CONTEXT_KEY = "cart";

    private final FlowSessionService flowSessionService;
    private final ProductService productService;
    private final ProductOptionRepository optionRepository;
    private final ObjectProvider<ClientGrantsProvider> grantsProvider;
    private final ObjectMapper objectMapper;

    /**
     * One cart line. {@code priceCents} is what is charged today; {@code listPriceCents} and
     * {@code creditCents} explain an upgrade (list price minus what the client already paid);
     * {@code trialDays} is how long a recurring item is free before its first charge.
     */
    public record CartItem(String widgetId, String productId, String optionId, String productName,
                            String optionName, long priceCents, String currency, String billingInterval,
                            String grantKey, Integer grantExpiryDays,
                            Long listPriceCents, Long creditCents, Integer trialDays) {

        public CartItem(String widgetId, String productId, String optionId, String productName,
                        String optionName, long priceCents, String currency, String billingInterval,
                        String grantKey, Integer grantExpiryDays) {
            this(widgetId, productId, optionId, productName, optionName, priceCents, currency, billingInterval,
                grantKey, grantExpiryDays, null, null, null);
        }

        @JsonIgnore
        public boolean recurring() {
            return billingInterval != null && !billingInterval.isBlank();
        }
    }

    public List<CartItem> getCart(String token) {
        FlowSession session = flowSessionService.get(token);
        return readCart(session);
    }

    /** Back-compat overload: prices for nobody in particular (list prices). */
    public List<CartItem> upsert(String token, String widgetId, String productId, String optionId) {
        return upsert(token, widgetId, productId, optionId, null);
    }

    /** Validates the product/option are active and on sale to this client, upserts a CartItem for
     *  this widgetId (replacing any prior selection from the same widget), re-prices the whole cart
     *  and persists it. */
    public List<CartItem> upsert(String token, String widgetId, String productId, String optionId,
                                 String clientUserId) {
        Product product = productService.getProduct(productId);
        ProductOption option = productService.getOption(productId, optionId);
        if (!product.isActive() || !option.isActive()) {
            throw new IllegalStateException("This option is not currently available");
        }
        Set<String> owned = ownedKeys(clientUserId);
        upgradeCredit(option, productService.listOptions(productId), owned); // throws when not on sale to them

        FlowSession session = flowSessionService.get(token);
        List<CartItem> cart = new ArrayList<>(readCart(session));
        cart.removeIf(item -> item.widgetId().equals(widgetId));
        cart.add(new CartItem(widgetId, product.getId(), option.getId(), product.getName(),
            option.getName(), option.getPriceCents(), option.getCurrency(), option.getBillingInterval(),
            option.getGrantKey(), grantExpiryDays(option.getBillingInterval())));

        List<CartItem> priced = price(cart, clientUserId, owned);
        writeCart(token, priced);
        return priced;
    }

    /**
     * The cart re-priced from today's catalogue for this client, and saved. Throws
     * {@link IllegalStateException} when an item is no longer on sale to them (inactive, or
     * already owned), so checkout never charges a stale or browser-made price.
     */
    public List<CartItem> priced(String token, String clientUserId) {
        List<CartItem> cart = getCart(token);
        if (cart.isEmpty()) return cart;
        List<CartItem> priced = price(cart, clientUserId, ownedKeys(clientUserId));
        if (!priced.equals(cart)) writeCart(token, priced);
        return priced;
    }

    /**
     * What each option of a product costs this client today, for display: the upgrade price (list
     * minus credit), whether they own it, and why it is not on sale to them when it is not.
     * {@code switchFrom} names the plan a subscriber has when this is another plan of the same
     * product: it is bought by changing the plan ({@link #planChange}), never through the cart.
     */
    public record Quote(String optionId, long priceCents, Long listPriceCents, Long creditCents,
                        boolean owned, String unavailable, String switchFrom) {
        public Quote(String optionId, long priceCents, Long listPriceCents, Long creditCents,
                     boolean owned, String unavailable) {
            this(optionId, priceCents, listPriceCents, creditCents, owned, unavailable, null);
        }
    }

    /** A subscriber moving from one plan of a product to another. {@code item} is the new plan as
     *  a cart line (what the change grants); {@code upgrade} is true when it costs more. */
    public record PlanChange(ProductOption from, ProductOption to, CartItem item, boolean upgrade) {}

    /**
     * Checks that this client may move to {@code optionId}: an active recurring option of an active
     * product, while they own a different recurring option of the same product. Ownership comes from
     * the grants SPI, never the request.
     *
     * @throws IllegalStateException when the change is not possible, with a message for the client
     */
    public PlanChange planChange(String productId, String optionId, String clientUserId) {
        if (clientUserId == null) throw new IllegalStateException("Sign in to change your plan");
        Product product = productService.getProduct(productId);
        ProductOption to = productService.getOption(productId, optionId);
        if (!product.isActive() || !to.isActive() || !isRecurring(to)) {
            throw new IllegalStateException("This plan is not currently available");
        }
        Set<String> owned = ownedKeys(clientUserId);
        if (to.getGrantKey() != null && owned.contains(to.getGrantKey())) {
            throw new IllegalStateException("You already have the " + to.getName() + " plan");
        }
        ProductOption from = ownedPlan(productService.listOptions(productId), owned)
            .orElseThrow(() -> new IllegalStateException("You have no plan to change"));
        if (!sameCurrency(from.getCurrency(), to.getCurrency())) {
            throw new IllegalStateException("This plan is billed in another currency");
        }
        CartItem item = new CartItem("plan-change", product.getId(), to.getId(), product.getName(),
            to.getName(), to.getPriceCents(), to.getCurrency(), to.getBillingInterval(),
            to.getGrantKey(), grantExpiryDays(to.getBillingInterval()));
        return new PlanChange(from, to, item, to.getPriceCents() > from.getPriceCents());
    }

    private static Optional<ProductOption> ownedPlan(List<ProductOption> productOptions, Set<String> owned) {
        return productOptions.stream()
            .filter(o -> isRecurring(o) && o.getGrantKey() != null && owned.contains(o.getGrantKey()))
            .max(Comparator.comparingLong(ProductOption::getPriceCents));
    }

    public List<Quote> quotes(List<ProductOption> productOptions, String clientUserId) {
        Set<String> owned = ownedKeys(clientUserId);
        List<Quote> out = new ArrayList<>();
        for (ProductOption o : productOptions) {
            if (!o.isActive()) continue;
            boolean has = o.getGrantKey() != null && owned.contains(o.getGrantKey());
            Optional<ProductOption> plan = isRecurring(o) && !has ? ownedPlan(productOptions, owned) : Optional.empty();
            if (plan.isPresent() && o.isActive()) {
                out.add(new Quote(o.getId(), o.getPriceCents(), null, null, false, null, plan.get().getName()));
                continue;
            }
            try {
                long credit = upgradeCredit(o, productOptions, owned);
                out.add(new Quote(o.getId(), o.getPriceCents() - credit, credit > 0 ? o.getPriceCents() : null,
                    credit > 0 ? credit : null, false, null));
            } catch (IllegalStateException e) {
                out.add(new Quote(o.getId(), o.getPriceCents(), null, null, has, e.getMessage()));
            }
        }
        return out;
    }

    /** Removes this widget's line (e.g. the visitor chose "No plan"). */
    public List<CartItem> remove(String token, String widgetId) {
        List<CartItem> cart = new ArrayList<>(getCart(token));
        if (cart.removeIf(item -> item.widgetId().equals(widgetId))) writeCart(token, cart);
        return cart;
    }

    private List<CartItem> price(List<CartItem> cart, String clientUserId, Set<String> owned) {
        List<CartItem> out = new ArrayList<>();
        List<ProductOption> cartOptions = new ArrayList<>();
        for (CartItem item : cart) {
            if (item.productId() == null || item.optionId() == null) { // not a catalogue line
                out.add(item);
                continue;
            }
            Product product = productService.getProduct(item.productId());
            ProductOption option = productService.getOption(item.productId(), item.optionId());
            if (!product.isActive() || !option.isActive()) {
                throw new IllegalStateException(option.getName() + " is no longer available");
            }
            cartOptions.add(option);
            long credit = upgradeCredit(option, productService.listOptions(item.productId()), owned);
            long list = option.getPriceCents();
            out.add(new CartItem(item.widgetId(), product.getId(), option.getId(), product.getName(),
                option.getName(), list - credit, option.getCurrency(), option.getBillingInterval(),
                option.getGrantKey(), grantExpiryDays(option.getBillingInterval()),
                credit > 0 ? list : null, credit > 0 ? credit : null, null));
        }
        int trial = trialDays(cartOptions, clientUserId, owned);
        if (trial <= 0) return out;
        return out.stream().map(i -> !i.recurring() ? i : new CartItem(i.widgetId(), i.productId(), i.optionId(),
            i.productName(), i.optionName(), i.priceCents(), i.currency(), i.billingInterval(), i.grantKey(),
            trial + 1, i.listPriceCents(), i.creditCents(), trial)).toList();
    }

    /**
     * What the client has already paid towards this one-time option: the price of the dearest
     * one-time option of the same product (and currency) they own. Zero for recurring options,
     * signed-out visitors and first purchases.
     *
     * @throws IllegalStateException when they own this option already, or a dearer one
     */
    static long upgradeCredit(ProductOption option, List<ProductOption> productOptions, Set<String> owned) {
        if (owned.isEmpty() || option.getGrantKey() == null) return 0;
        if (owned.contains(option.getGrantKey())) {
            throw new IllegalStateException("You already have " + option.getName());
        }
        if (isRecurring(option)) {
            // One plan per product: a second Stripe subscription would bill twice.
            productOptions.stream()
                .filter(o -> isRecurring(o) && o.getGrantKey() != null && owned.contains(o.getGrantKey()))
                .findFirst().ifPresent(o -> {
                    throw new IllegalStateException("You already have the " + o.getName()
                        + " plan. Switch plans instead of buying a second one.");
                });
            return 0;
        }
        ProductOption best = productOptions.stream()
            .filter(o -> !isRecurring(o) && o.getGrantKey() != null && owned.contains(o.getGrantKey()))
            .filter(o -> sameCurrency(o.getCurrency(), option.getCurrency()))
            .max(Comparator.comparingLong(ProductOption::getPriceCents)).orElse(null);
        if (best == null) return 0;
        if (best.getPriceCents() >= option.getPriceCents()) {
            throw new IllegalStateException("You already have " + best.getName() + ", which includes this");
        }
        return best.getPriceCents();
    }

    /**
     * Free days before a recurring item's first charge: the honeymoon of a one-time option in the
     * same cart, or what is left of the honeymoon of the newest package the client already owns.
     */
    private int trialDays(List<ProductOption> cartOptions, String clientUserId, Set<String> owned) {
        if (cartOptions.stream().noneMatch(CartService::isRecurring)) return 0;
        int inCart = cartOptions.stream().filter(o -> !isRecurring(o) && o.getHoneymoonTierKey() != null)
            .mapToInt(ProductOption::getHoneymoonDays).max().orElse(0);
        if (inCart > 0) return inCart;
        ClientGrantsProvider p = clientUserId == null ? null : grantsProvider.getIfAvailable();
        if (p == null) return 0;
        Instant now = Instant.now();
        int best = 0;
        for (String key : owned) {
            Optional<ProductOption> pkg = optionRepository.findByGrantKey(key).stream()
                .filter(o -> !isRecurring(o) && o.getHoneymoonTierKey() != null && o.getHoneymoonDays() > 0)
                .max(Comparator.comparingInt(ProductOption::getHoneymoonDays));
            if (pkg.isEmpty()) continue;
            Optional<Instant> at = p.grantedAt(clientUserId, key);
            if (at.isEmpty()) continue;
            long left = pkg.get().getHoneymoonDays() - Duration.between(at.get(), now).toDays();
            if (left > best) best = (int) left;
        }
        return best;
    }

    private Set<String> ownedKeys(String clientUserId) {
        if (clientUserId == null) return Set.of();
        ClientGrantsProvider p = grantsProvider.getIfAvailable();
        Set<String> keys = p == null ? null : p.ownedKeys(clientUserId);
        return keys == null ? Set.of() : keys;
    }

    private static boolean isRecurring(ProductOption o) {
        return o.getBillingInterval() != null && !o.getBillingInterval().isBlank();
    }

    private static boolean sameCurrency(String a, String b) {
        return Objects.equals(a == null ? "usd" : a.toLowerCase(), b == null ? "usd" : b.toLowerCase());
    }

    private List<CartItem> readCart(FlowSession session) {
        if (session.getContextJson() == null || session.getContextJson().isBlank()) {
            return List.of();
        }
        try {
            Map<String, Object> context = objectMapper.readValue(session.getContextJson(), new TypeReference<Map<String, Object>>() {});
            Object raw = context.get(CONTEXT_KEY);
            if (raw == null) return List.of();
            return objectMapper.convertValue(raw, new TypeReference<List<CartItem>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private static Integer grantExpiryDays(String billingInterval) {
        if (billingInterval == null || billingInterval.isBlank()) return null;
        return switch (billingInterval.toLowerCase()) {
            case "month" -> 31;
            case "year"  -> 366;
            default      -> 31;
        };
    }

    private void writeCart(String token, List<CartItem> cart) {
        try {
            String patch = objectMapper.writeValueAsString(Map.of(CONTEXT_KEY, cart));
            flowSessionService.updateContext(token, patch);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to persist cart", e);
        }
    }
}
