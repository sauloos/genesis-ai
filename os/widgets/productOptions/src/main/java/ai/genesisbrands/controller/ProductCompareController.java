package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Product;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.quota.QuotaProperties;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.CartService;
import ai.genesisbrands.service.CartService.CartItem;
import ai.genesisbrands.service.ClientGrantsProvider;
import ai.genesisbrands.service.ProductService;
import ai.genesisbrands.service.compare.ProductCompareContributor;
import ai.genesisbrands.service.compare.ProductCompareContributor.Group;
import ai.genesisbrands.service.compare.ProductCompareContributor.Row;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

/**
 * The productOptions compare layout's data: grouped rows from every {@link ProductCompareContributor},
 * this client's price for each option (an upgrade at the difference, what they own, what is not on
 * sale to them), the column to compare against and the first-days timeline. Prices come from the
 * cart's own pricing, so the table shows exactly what checkout will charge.
 *
 * <ul>
 *   <li>{@code against=owned}: the baseline is the option the client owns (upgrade page).</li>
 *   <li>{@code against=honeymoon}: the baseline is the plan matching the tier that the package in
 *       this flow session's cart (or one the client owns, while its first days last) includes.</li>
 * </ul>
 */
@RestController
public class ProductCompareController {

    private static final Logger log = LoggerFactory.getLogger(ProductCompareController.class);

    private final ProductService products;
    private final QuotaProperties quotaProps;
    private final CartService cart;
    private final ClientAuthHelper clientAuthHelper;
    private final List<ProductCompareContributor> contributors;
    private final ObjectProvider<ClientGrantsProvider> grants;

    public ProductCompareController(ProductService products, QuotaProperties quotaProps, CartService cart,
                                    ClientAuthHelper clientAuthHelper, List<ProductCompareContributor> contributors,
                                    ObjectProvider<ClientGrantsProvider> grants) {
        this.products = products;
        this.quotaProps = quotaProps;
        this.cart = cart;
        this.clientAuthHelper = clientAuthHelper;
        this.contributors = contributors;
        this.grants = grants;
    }

    public record OptionView(String id, String name, String description, long listPriceCents, long priceCents,
                             Long creditCents, String currency, String billingInterval, String grantKey,
                             boolean owned, String unavailable, String featuresJson, String switchFrom) {}
    public record Baseline(String optionId, String reason) {}
    public record Timeline(String packageName, Long packagePriceCents, String currency, String tierName,
                           Instant startsAt, Instant endsAt, int days) {}
    public record CompareView(String productId, String productName, List<OptionView> options, List<Group> groups,
                              Baseline baseline, Timeline timeline, boolean signedIn) {}

    @GetMapping("/api/public/products/{productId}/compare")
    public ResponseEntity<?> compare(@PathVariable String productId,
                                     @RequestParam(required = false) String session,
                                     @RequestParam(required = false) String against,
                                     @RequestParam(required = false, defaultValue = "false") boolean none,
                                     HttpServletRequest req) {
        Product product;
        try {
            product = products.getProduct(productId);
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "No such product"));
        }
        if (!product.isActive()) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "No such product"));
        String clientUserId = clientAuthHelper.resolve(req).map(ClientUser::getId).orElse(null);
        List<ProductOption> all = products.listOptions(productId);
        List<ProductOption> active = all.stream().filter(ProductOption::isActive).toList();

        Map<String, CartService.Quote> quotes = new LinkedHashMap<>();
        cart.quotes(all, clientUserId).forEach(q -> quotes.put(q.optionId(), q));
        List<OptionView> views = active.stream().map(o -> {
            CartService.Quote q = quotes.get(o.getId());
            return new OptionView(o.getId(), o.getName(), o.getDescription(), o.getPriceCents(),
                q == null ? o.getPriceCents() : q.priceCents(), q == null ? null : q.creditCents(), o.getCurrency(),
                o.getBillingInterval(), o.getGrantKey(), q != null && q.owned(), q == null ? null : q.unavailable(),
                o.getFeaturesJson(), q == null ? null : q.switchFrom());
        }).toList();

        ProductCompareContributor.Context ctx = new ProductCompareContributor.Context(product, active, none, clientUserId);
        List<Group> groups = merge(contributors, ctx);

        Baseline baseline = null;
        Timeline timeline = null;
        if ("honeymoon".equals(against)) {
            Optional<Package> pkg = packageInCart(session, clientUserId).or(() -> ownedPackage(clientUserId));
            if (pkg.isPresent()) {
                Package p = pkg.get();
                String tierKey = p.option().getHoneymoonTierKey();
                ProductOption plan = active.stream()
                    .filter(o -> o.getBillingInterval() != null && !o.getBillingInterval().isBlank())
                    .filter(o -> tierKey.equals(quotaProps.getGrantTiers().get(o.getGrantKey())))
                    .min(Comparator.comparingLong(ProductOption::getPriceCents)).orElse(null);
                if (plan != null) baseline = new Baseline(plan.getId(), "first-days");
                String tierName = plan != null ? plan.getName()
                    : Character.toUpperCase(tierKey.charAt(0)) + tierKey.substring(1);
                Instant ends = p.startsAt().plus(Duration.ofDays(p.option().getHoneymoonDays()));
                timeline = new Timeline(p.option().getName(), p.chargedCents(), p.option().getCurrency(), tierName,
                    p.startsAt(), ends, p.option().getHoneymoonDays());
            }
        }
        if (baseline == null && ("owned".equals(against) || "honeymoon".equals(against))) {
            Optional<OptionView> mine = views.stream().filter(OptionView::owned)
                .max(Comparator.comparingLong(OptionView::listPriceCents));
            if (mine.isPresent()) baseline = new Baseline(mine.get().id(), "owned");
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new CompareView(product.getId(), product.getName(), views, groups, baseline, timeline,
                clientUserId != null));
    }

    /** Groups from every contributor, merged by key and sorted; a failing contributor is skipped. */
    static List<Group> merge(List<ProductCompareContributor> contributors, ProductCompareContributor.Context ctx) {
        Map<String, Group> byKey = new LinkedHashMap<>();
        for (ProductCompareContributor c : contributors) {
            List<Group> groups;
            try {
                groups = c.rows(ctx);
            } catch (RuntimeException e) {
                log.warn("Compare rows from {} failed: {}", c.getClass().getSimpleName(), e.getMessage());
                continue;
            }
            for (Group g : groups == null ? List.<Group>of() : groups) {
                Group prior = byKey.get(g.key());
                if (prior == null) {
                    byKey.put(g.key(), new Group(g.key(), g.label(), g.note(), g.tone(), g.order(), new ArrayList<>(g.rows())));
                } else {
                    List<Row> rows = new ArrayList<>(prior.rows());
                    rows.addAll(g.rows());
                    // Either side may leave label or note out (both may): keep the first one given.
                    byKey.put(g.key(), new Group(g.key(), prior.label() != null ? prior.label() : g.label(),
                        prior.note() != null ? prior.note() : g.note(), prior.tone(), prior.order(), rows));
                }
            }
        }
        return byKey.values().stream()
            .map(g -> new Group(g.key(), g.label(), g.note(), g.tone(), g.order(),
                g.rows().stream().filter(r -> !r.cells().isEmpty()).sorted(Comparator.comparingInt(Row::order)).toList()))
            .filter(g -> !g.rows().isEmpty())
            .sorted(Comparator.comparingInt(Group::order)).toList();
    }

    private record Package(ProductOption option, Instant startsAt, Long chargedCents) {}

    /** A one-time option with first days in this session's cart: those days start today. */
    private Optional<Package> packageInCart(String token, String clientUserId) {
        if (token == null || token.isBlank()) return Optional.empty();
        List<CartItem> items;
        try {
            items = cart.priced(token, clientUserId);
        } catch (RuntimeException e) {
            try { items = cart.getCart(token); } catch (RuntimeException ignored) { return Optional.empty(); }
        }
        for (CartItem item : items) {
            if (item.recurring() || item.optionId() == null) continue;
            Optional<ProductOption> o = products.findOptionById(item.optionId())
                .filter(x -> x.getHoneymoonTierKey() != null && x.getHoneymoonDays() > 0);
            if (o.isPresent()) return Optional.of(new Package(o.get(), Instant.now(), item.priceCents()));
        }
        return Optional.empty();
    }

    /** The newest package the client owns whose first days are still running. */
    private Optional<Package> ownedPackage(String clientUserId) {
        ClientGrantsProvider p = clientUserId == null ? null : grants.getIfAvailable();
        if (p == null) return Optional.empty();
        Set<String> owned = p.ownedKeys(clientUserId);
        Package best = null;
        for (String key : owned == null ? Set.<String>of() : owned) {
            for (ProductOption o : products.findOptionsByGrantKey(key)) {
                if (o.getBillingInterval() != null && !o.getBillingInterval().isBlank()) continue;
                if (o.getHoneymoonTierKey() == null || o.getHoneymoonDays() <= 0) continue;
                Optional<Instant> at = p.grantedAt(clientUserId, key);
                if (at.isEmpty() || at.get().plus(Duration.ofDays(o.getHoneymoonDays())).isBefore(Instant.now())) continue;
                if (best == null || at.get().isAfter(best.startsAt())) best = new Package(o, at.get(), null);
            }
        }
        return Optional.ofNullable(best);
    }
}
