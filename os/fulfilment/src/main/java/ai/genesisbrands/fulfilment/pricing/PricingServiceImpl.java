package ai.genesisbrands.fulfilment.pricing;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PricingRule;
import ai.genesisbrands.fulfilment.PricingRuleRepository;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PrintRouter;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.routing.PartnerVariants;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.ShipTo;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Prices a resource from partner cost (or the template's admin-set estimate) and the admin's
 * {@link PricingRule}s. The arithmetic is {@link PricingMath}; this class gathers the inputs.
 * <ul>
 *   <li>Cost: the first {@link PrintRouter} candidate that quotes in the quote currency. When no
 *       router bean exists, none can make it, the partner call fails or it quotes another
 *       currency, the template's {@code baseCostJson} estimate is used, with shipping from the
 *       general settings' {@code estimatedShipping}. No estimate and no partner means
 *       {@link IllegalArgumentException}.</li>
 *   <li>Currency: the SETTINGS rule's {@code currencyByCountry}, else {@code defaultCurrency},
 *       else USD (GB defaults to GBP when no settings exist).</li>
 *   <li>Rush: set {@code "rush": true} in the resource's options JSON.</li>
 *   <li>Tier discount: from an optional {@link ClientTierResolver}.</li>
 *   <li>Tax: an optional {@link TaxCalculator}; zero without one.</li>
 *   <li>The quote lives for {@code quoteTtlMinutes} (default 30) and is persisted as
 *       {@link PrintQuote}. Partner identity and cost never leave this class except in that
 *       admin-only row.</li>
 * </ul>
 */
@Service
public class PricingServiceImpl implements PricingService {

    private static final Logger log = LoggerFactory.getLogger(PricingServiceImpl.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final TypeReference<List<Map<String, Object>>> LIST = new TypeReference<>() {};
    /** Partner costs move slowly; a live partner call per catalogue card made every catalogue page wait seconds. */
    static final Duration PARTNER_COST_TTL = Duration.ofMinutes(30);
    private final java.util.concurrent.ConcurrentHashMap<String, TimedCost> partnerCosts = new java.util.concurrent.ConcurrentHashMap<>();

    private record TimedCost(Cost cost, Instant at) {}
    static final String DEFAULT_RULE_KEY = "*";
    static final String SETTINGS_KEY = "general";

    private final PrintTemplateRepository templates;
    private final PricingRuleRepository rules;
    private final PrintQuoteRepository quotes;
    private final ObjectProvider<PrintRouter> router;
    private final ObjectProvider<TaxCalculator> tax;
    private final ObjectProvider<ClientTierResolver> tiers;
    private final ObjectMapper json = new ObjectMapper();

    public PricingServiceImpl(PrintTemplateRepository templates, PricingRuleRepository rules,
                              PrintQuoteRepository quotes, ObjectProvider<PrintRouter> router,
                              ObjectProvider<TaxCalculator> tax, ObjectProvider<ClientTierResolver> tiers) {
        this.templates = templates;
        this.rules = rules;
        this.quotes = quotes;
        this.router = router;
        this.tax = tax;
        this.tiers = tiers;
    }

    @Override
    @Transactional
    public Quote quote(ClientResource resource, int quantity, String country) {
        return estimate(resource, quantity, country, true, true).quote();
    }

    @Override
    @Transactional
    public Estimate estimate(ClientResource resource, int quantity, String country, boolean keep, boolean kitPerk) {
        if (quantity < 1) throw new IllegalArgumentException("Quantity must be at least 1");
        PrintTemplate template = templates.findById(resource.getTemplateId())
            .orElseThrow(() -> new IllegalArgumentException("Unknown template"));
        if (template.isDigitalOnly()) throw new IllegalArgumentException("This item is digital only");

        Map<String, Object> settings = settings();
        String ctry = country == null ? "" : country.toUpperCase(Locale.ROOT);
        String currency = currencyFor(settings, ctry);
        Map<String, Object> options = parseMap(resource.getOptionsJson());
        boolean rush = Boolean.parseBoolean(String.valueOf(options.get("rush")));

        Cost cost = cost(template, resource, quantity, ctry, currency, options, settings);

        PricingRule rule = rules.findByScopeAndScopeKey(PricingRule.SCOPE_CATEGORY, template.getCategory())
            .filter(PricingRule::isActive)
            .or(() -> rules.findByScopeAndScopeKey(PricingRule.SCOPE_CATEGORY, DEFAULT_RULE_KEY).filter(PricingRule::isActive))
            .orElse(null);
        BigDecimal tierPercent = tiers.stream().findFirst()
            .flatMap(t -> t.tierKey(resource.getClientRef()))
            .flatMap(k -> rules.findByScopeAndScopeKey(PricingRule.SCOPE_TIER, k))
            .filter(PricingRule::isActive).map(PricingRule::getDiscountPercent).orElse(null);

        PricingMath.Result r = PricingMath.price(new PricingMath.Input(
            cost.unitCost, quantity, cost.shipping,
            rule == null ? null : rule.getMarkupPercent(),
            rule == null ? null : volumeDiscount(rule, quantity),
            tierPercent,
            rush && rule != null ? rule.getRushPercent() : null,
            rule == null ? null : perCurrency(rule.getHandlingFeesJson(), currency, rule.getHandlingFee(), rule.getCurrency()),
            rule == null ? null : perCurrency(rule.getMinMarginJson(), currency, null, null),
            rule == null ? null : rule.getMinGrossMarginPercent()));

        // A kit perk: the first order of a kit item gets freeQty units free (shipping is still charged).
        int free = kitPerk ? Math.min(quantity, freeUnitsFor(resource, options)) : 0;
        BigDecimal lineTotal = r.lineTotal();
        if (free > 0) {
            lineTotal = lineTotal.subtract(r.unitPrice().multiply(BigDecimal.valueOf(free)))
                .max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal taxable = lineTotal.add(r.shippingAndHandling());
        BigDecimal taxAmount = tax.getIfAvailable(() -> TaxCalculator.NONE).tax(currency, ctry, taxable)
            .setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = taxable.add(taxAmount);

        int ttl = number(settings.get("quoteTtlMinutes"), 30).intValue();
        Instant now = Instant.now();
        PrintQuote row = new PrintQuote();
        row.setId(keep ? UUID.randomUUID().toString() : null);
        row.setClientRef(resource.getClientRef());
        row.setResourceId(resource.getId());
        row.setQuantity(quantity);
        row.setCountry(ctry.isEmpty() ? null : ctry);
        row.setCurrency(currency);
        row.setUnitPrice(r.unitPrice());
        row.setLineTotal(lineTotal);
        row.setFreeUnits(free);
        row.setShipping(r.shippingAndHandling());
        row.setTax(taxAmount);
        row.setTotal(total);
        row.setExpiresAt(now.plus(Duration.ofMinutes(ttl)));
        row.setPartnerId(cost.partnerId);
        row.setUnitCost(cost.unitCost);
        row.setCostSource(cost.partnerId == null ? "ESTIMATE" : "PARTNER");
        row.setCreatedAt(now);
        // A price probe for a product not made yet (the gallery's "from" prices) is never kept:
        // there is nothing to order it against, and a quote row needs its product.
        if (keep && resource.getId() != null) quotes.save(row);

        Quote q = new Quote(row.getId(), row.getExpiresAt(),
            List.of(new QuoteLine(resource.getId(), quantity, r.unitPrice(), lineTotal, free)),
            r.shippingAndHandling(), taxAmount, total, currency);
        return new Estimate(q, cost.partnerId, cost.minDays, cost.maxDays);
    }

    /** Past order lines, to give a kit perk on the first order only; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.PrintOrderLineRepository orderLines;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOrderLines(ai.genesisbrands.fulfilment.PrintOrderLineRepository orderLines) {
        this.orderLines = orderLines;
    }

    /**
     * The free units a resource's kit perk still gives: its {@code freeQty} option when no order
     * for it is live or done (a cancelled order gives the perk back), else 0.
     */
    int freeUnitsFor(ClientResource resource, Map<String, Object> options) {
        int freeQty = number(options.get("freeQty"), 0).intValue();
        if (freeQty <= 0 || options.get("kitItemId") == null) return 0;
        if (orderLines != null && resource.getId() != null) {
            boolean used = orderLines.findByResourceId(resource.getId()).stream()
                .anyMatch(l -> !ai.genesisbrands.fulfilment.PrintOrder.CANCELLED.equals(l.getStatus()));
            if (used) return 0;
        }
        return freeQty;
    }

    /** Rebuilds a persisted quote for an order. Partner cost and identity are not part of the result. */
    @Override
    public Optional<Quote> findQuote(String quoteId) {
        if (quoteId == null || quoteId.isBlank()) return Optional.empty();
        return quotes.findById(quoteId).map(q -> new Quote(q.getId(), q.getExpiresAt(),
            List.of(new QuoteLine(q.getResourceId(), q.getQuantity(), q.getUnitPrice(), q.getLineTotal(),
                q.getFreeUnits() == null ? 0 : q.getFreeUnits())),
            q.getShipping(), q.getTax(), q.getTotal(), q.getCurrency()));
    }

    @Override
    public Optional<BigDecimal> fromPrice(PrintTemplate template, String currency) {
        if (template.isDigitalOnly()) return Optional.empty();
        BigDecimal unitCost = perCurrency(template.getBaseCostJson(), currency, null, null);
        if (unitCost == null) return Optional.empty();
        PricingRule rule = rules.findByScopeAndScopeKey(PricingRule.SCOPE_CATEGORY, template.getCategory())
            .filter(PricingRule::isActive)
            .or(() -> rules.findByScopeAndScopeKey(PricingRule.SCOPE_CATEGORY, DEFAULT_RULE_KEY).filter(PricingRule::isActive))
            .orElse(null);
        PricingMath.Result r = PricingMath.price(new PricingMath.Input(unitCost, 1, BigDecimal.ZERO,
            rule == null ? null : rule.getMarkupPercent(), null, null, null,
            rule == null ? null : perCurrency(rule.getHandlingFeesJson(), currency, rule.getHandlingFee(), rule.getCurrency()),
            rule == null ? null : perCurrency(rule.getMinMarginJson(), currency, null, null),
            rule == null ? null : rule.getMinGrossMarginPercent()));
        return Optional.of(r.lineTotal());
    }

    /**
     * Admin-only preview of the maths for a template at a quantity, from its base cost estimate
     * (no partner call, nothing persisted). Includes cost and margin, so it must never be exposed
     * to clients.
     *
     * @param tierKey optional subscription tier key to apply its discount
     */
    public Preview preview(PrintTemplate template, int quantity, String country, String tierKey, boolean rush) {
        Map<String, Object> settings = settings();
        String ctry = country == null ? "" : country.toUpperCase(Locale.ROOT);
        String currency = currencyFor(settings, ctry);
        BigDecimal unitCost = perCurrency(template.getBaseCostJson(), currency, null, null);
        if (unitCost == null) throw new IllegalArgumentException("Template has no base cost estimate in " + currency);
        Object ship = settings.get("estimatedShipping");
        BigDecimal shipping = ship instanceof Map<?, ?> m ? number(m.get(currency), 0) : BigDecimal.ZERO;
        PricingRule rule = rules.findByScopeAndScopeKey(PricingRule.SCOPE_CATEGORY, template.getCategory())
            .filter(PricingRule::isActive)
            .or(() -> rules.findByScopeAndScopeKey(PricingRule.SCOPE_CATEGORY, DEFAULT_RULE_KEY).filter(PricingRule::isActive))
            .orElse(null);
        BigDecimal tierPercent = tierKey == null || tierKey.isBlank() ? null
            : rules.findByScopeAndScopeKey(PricingRule.SCOPE_TIER, tierKey).filter(PricingRule::isActive)
                .map(PricingRule::getDiscountPercent).orElse(null);
        PricingMath.Result r = PricingMath.price(new PricingMath.Input(
            unitCost, quantity, shipping,
            rule == null ? null : rule.getMarkupPercent(),
            rule == null ? null : volumeDiscount(rule, quantity), tierPercent,
            rush && rule != null ? rule.getRushPercent() : null,
            rule == null ? null : perCurrency(rule.getHandlingFeesJson(), currency, rule.getHandlingFee(), rule.getCurrency()),
            rule == null ? null : perCurrency(rule.getMinMarginJson(), currency, null, null),
            rule == null ? null : rule.getMinGrossMarginPercent()));
        BigDecimal revenue = r.lineTotal().add(r.shippingAndHandling());
        BigDecimal costTotal = unitCost.multiply(BigDecimal.valueOf(quantity)).add(shipping);
        return new Preview(currency, unitCost, r.unitPrice(), r.lineTotal(), r.shippingAndHandling(),
            revenue.subtract(costTotal).setScale(2, RoundingMode.HALF_UP), r.floorApplied(), rule != null);
    }

    /** Admin-only preview result; contains cost and margin. */
    public record Preview(String currency, BigDecimal unitCost, BigDecimal unitPrice, BigDecimal lineTotal,
                          BigDecimal shippingAndHandling, BigDecimal grossMargin, boolean floorApplied,
                          boolean ruleFound) {}

    /** Resolves the cost inputs: partner quote first, template estimate otherwise. */
    private Cost cost(PrintTemplate template, ClientResource resource, int quantity, String country,
                      String currency, Map<String, Object> options, Map<String, Object> settings) {
        PrintRouter r = router.getIfAvailable();
        if (r != null) {
            try {
                Map<String, String> chosen = new LinkedHashMap<>();
                options.forEach((k, v) -> {
                    if (!"rush".equals(k) && v != null && !(v instanceof Map) && !(v instanceof List)) chosen.put(k, String.valueOf(v));
                });
                for (PrintPartner partner : r.candidates(template, country)) {
                    PartnerVariants.Resolved variant = PartnerVariants.resolve(template, partner.partnerId(), chosen, country).orElse(null);
                    if (variant == null) continue;
                    String key = partner.partnerId() + "|" + variant.sku() + "|" + quantity + "|" + country + "|" + currency
                        + "|" + new java.util.TreeMap<>(variant.options() == null ? Map.of() : variant.options());
                    TimedCost hit = partnerCosts.get(key);
                    if (hit != null && hit.at().plus(PARTNER_COST_TTL).isAfter(Instant.now())) return hit.cost();
                    PartnerQuote pq = partner.quote(partnerOrder(resource, variant.sku(), quantity, country, currency, variant.options()));
                    if (pq == null || !currency.equalsIgnoreCase(pq.currency()) || pq.lines().isEmpty()) continue;
                    BigDecimal lineCost = pq.lines().get(0).lineCost();
                    BigDecimal unit = lineCost.divide(BigDecimal.valueOf(quantity), 4, RoundingMode.HALF_UP);
                    Cost c = new Cost(unit, pq.shippingCost(), partner.partnerId(), pq.minDays(), pq.maxDays());
                    if (partnerCosts.size() > 5000) partnerCosts.clear();
                    partnerCosts.put(key, new TimedCost(c, Instant.now()));
                    return c;
                }
            } catch (RuntimeException e) {
                log.warn("Partner quote failed for template {}, using the estimate: {}", template.getId(), e.getMessage());
            }
        }
        // A decoration with its own estimate (a DTF transfer costs less than stitching) wins.
        BigDecimal estimate = ai.genesisbrands.fulfilment.render.Decorations
            .baseCost(template.getPrintSpecJson(), options.get(ai.genesisbrands.fulfilment.render.Decorations.OPTION), currency)
            .map(BigDecimal::valueOf)
            .orElseGet(() -> perCurrency(template.getBaseCostJson(), currency, null, null));
        if (estimate == null) throw new IllegalArgumentException("No print partner can make this item for that country");
        Object ship = settings.get("estimatedShipping");
        BigDecimal shipping = ship instanceof Map<?, ?> m ? number(m.get(currency), 0) : BigDecimal.ZERO;
        return new Cost(estimate, shipping, null, null, null);
    }

    private PartnerOrder partnerOrder(ClientResource resource, String sku, int quantity, String country,
                                      String currency, Map<String, String> opts) {
        ShipTo to = new ShipTo(null, null, null, null, null, null, null, country, null, null);
        return new PartnerOrder(null, null,
            List.of(new PartnerOrderLine(resource.getId(), sku, quantity, opts, Map.of())), to, currency, null);
    }

    private BigDecimal volumeDiscount(PricingRule rule, int quantity) {
        BigDecimal best = null;
        int bestMin = -1;
        try {
            for (Map<String, Object> t : rule.getVolumeTiersJson() == null ? List.<Map<String, Object>>of()
                : json.readValue(rule.getVolumeTiersJson(), LIST)) {
                int min = number(t.get("minQty"), 0).intValue();
                if (min <= quantity && min > bestMin) {
                    bestMin = min;
                    best = number(t.get("discountPercent"), 0);
                }
            }
        } catch (Exception e) {
            log.warn("Unreadable volume tiers on rule {}", rule.getId());
        }
        return best;
    }

    private Map<String, Object> settings() {
        return rules.findByScopeAndScopeKey(PricingRule.SCOPE_SETTINGS, SETTINGS_KEY)
            .filter(PricingRule::isActive).map(r -> parseMap(r.getSettingsJson())).orElse(Map.of());
    }

    private static String currencyFor(Map<String, Object> settings, String country) {
        if (settings.get("currencyByCountry") instanceof Map<?, ?> m && m.get(country) != null) {
            return String.valueOf(m.get(country)).toUpperCase(Locale.ROOT);
        }
        if (settings.get("defaultCurrency") != null) return String.valueOf(settings.get("defaultCurrency")).toUpperCase(Locale.ROOT);
        return "GB".equals(country) ? "GBP" : "USD";
    }

    /** Reads {@code currency} from a JSON map, else the legacy single value when its currency matches. */
    private BigDecimal perCurrency(String jsonMap, String currency, BigDecimal legacy, String legacyCurrency) {
        Map<String, Object> m = parseMap(jsonMap);
        if (m.get(currency) != null) return number(m.get(currency), 0);
        if (legacy != null && (legacyCurrency == null || legacyCurrency.equalsIgnoreCase(currency))) return legacy;
        return null;
    }

    private Map<String, Object> parseMap(String text) {
        if (text == null || text.isBlank()) return Map.of();
        try {
            return json.readValue(text, MAP);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static BigDecimal number(Object v, Number fallback) {
        if (v == null) return new BigDecimal(fallback.toString());
        try {
            return new BigDecimal(String.valueOf(v));
        } catch (NumberFormatException e) {
            return new BigDecimal(fallback.toString());
        }
    }

    private record Cost(BigDecimal unitCost, BigDecimal shipping, String partnerId, Integer minDays, Integer maxDays) {}
}
