package ai.genesisbrands.printpartner.printify;

import ai.genesisbrands.platform.print.PartnerHttp;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PartnerVariant;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintPartnerException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Printify (print-on-demand network: apparel, caps with embroidery, mugs, bags). Inert until
 * {@code genesis.print-partners.printify.api-key} is set. Field names live in {@link PrintifyMapping};
 * the SKU format in {@link PrintifySku}.
 *
 * <p>Exact products: a SKU names one blueprint (the exact blank, brand and model) at one provider,
 * so the product a template shows is the product made. The SKU's position fixes the decoration
 * (embroidery or print); set the template's print spec {@code decoration} to match.
 *
 * <p>Costs: Printify's catalogue has no prices. Quotes read each variant's cost from a product
 * of the same blueprint and provider in the shop (create one in Printify to enable live costs);
 * without one, quote fails and pricing uses the template's own cost estimate. Shipping is live.
 *
 * <p>Printify has no sandbox, so sandbox mode (the default) never creates an order: submit returns
 * a {@code sandbox:} reference. Live mode creates the order and sends it to production at once
 * (the runtime has already held it for the cancel window). Set the shop to manual order approval
 * so nothing else in Printify can send an order to production.
 */
@Component
public class PrintifyPartner implements PrintPartner {

    static final String SANDBOX_PREFIX = "sandbox:";
    private static final Duration COST_TTL = Duration.ofHours(1);

    private final PrintifyProperties props;
    private final PartnerHttp http;
    private final Clock clock;

    private volatile String shopId;
    private volatile Map<String, Long> costs;
    private volatile Instant costsAt = Instant.EPOCH;

    @Autowired
    public PrintifyPartner(PrintifyProperties props) {
        this(props, new PartnerHttp(), Clock.systemUTC());
    }

    PrintifyPartner(PrintifyProperties props, PartnerHttp http, Clock clock) {
        this.props = props;
        this.http = http;
        this.clock = clock;
    }

    @Override
    public String partnerId() {
        return "printify";
    }

    @Override
    public String displayName() {
        return "Printify";
    }

    @Override
    public boolean configured() {
        return props.getApiKey() != null && !props.getApiKey().isBlank();
    }

    @Override
    public boolean sandbox() {
        return props.isSandbox();
    }

    @Override
    public boolean supports(String templateSku, String country) {
        return configured() && PrintifySku.parse(templateSku) != null && country != null && country.length() == 2;
    }

    @Override
    public PartnerQuote quote(PartnerOrder order) {
        List<PartnerQuote.LineCost> lines = new ArrayList<>();
        BigDecimal goods = BigDecimal.ZERO;
        for (PartnerOrderLine l : order.lines()) {
            PrintifySku sku = PrintifyMapping.orderable(l.sku());
            Long cents = cost(sku);
            if (cents == null) {
                throw PrintPartnerException.permanent("Printify has no cost for " + sku.costKey()
                    + ": create a product of blueprint " + sku.blueprint() + " with provider " + sku.provider() + " in the Printify shop");
            }
            BigDecimal unit = PrintifyMapping.cents(cents);
            BigDecimal line = unit.multiply(BigDecimal.valueOf(l.quantity()));
            lines.add(new PartnerQuote.LineCost(l.lineId(), unit, line));
            goods = goods.add(line);
        }
        PartnerHttp.Response r = http.postJson(shopUrl("/orders/shipping.json"), PrintifyMapping.shippingBody(order), headers());
        if (!r.ok()) throw PartnerHttp.failure("Printify", r);
        JsonNode ship = PrintifyMapping.read(r.body());
        JsonNode field = ship.path(PrintifyMapping.shippingField(order.shippingMethod()));
        if (!field.isNumber()) field = ship.path("standard");
        if (!field.isNumber()) throw PrintPartnerException.permanent("Printify does not ship this order to " + order.shipTo().country());
        BigDecimal shipping = PrintifyMapping.cents(field.asLong());
        return new PartnerQuote(partnerId(), "USD", lines, shipping, goods.add(shipping), null, null, null);
    }

    @Override
    public PartnerStatus submit(PartnerOrder order) {
        order.lines().forEach(l -> PrintifyMapping.orderable(l.sku()));
        String key = PrintifyMapping.externalId(order);
        if (props.isSandbox()) return PartnerStatus.of(SANDBOX_PREFIX + key, PartnerStatus.State.RECEIVED);
        PartnerHttp.Response r = http.postJson(shopUrl("/orders.json"), PrintifyMapping.orderBody(order), headers());
        String id;
        if (r.ok()) {
            id = PrintifyMapping.read(r.body()).path("id").asText(null);
            if (id == null) throw PrintPartnerException.retryable("Printify accepted the order without an id");
        } else {
            // A retry after a lost reply: Printify refuses a second order with our external_id.
            id = findByExternalId(key, order.orderId());
            if (id == null) throw PartnerHttp.failure("Printify", r);
        }
        PartnerStatus now = status(id);
        if (now.state() == PartnerStatus.State.RECEIVED) {
            PartnerHttp.Response send = http.postJson(shopUrl("/orders/" + id + "/send_to_production.json"), "{}", headers());
            if (!send.ok()) throw PartnerHttp.failure("Printify", send);
            return PartnerStatus.of(id, PartnerStatus.State.IN_PRODUCTION);
        }
        return now;
    }

    @Override
    public PartnerStatus status(String partnerRef) {
        if (partnerRef != null && partnerRef.startsWith(SANDBOX_PREFIX)) {
            return PartnerStatus.of(partnerRef, PartnerStatus.State.RECEIVED);
        }
        PartnerHttp.Response r = http.get(shopUrl("/orders/" + partnerRef + ".json"), headers());
        if (!r.ok()) throw PartnerHttp.failure("Printify", r);
        return PrintifyMapping.parseOrder(partnerRef, PrintifyMapping.read(r.body()));
    }

    @Override
    public boolean cancel(String partnerRef) {
        if (partnerRef != null && partnerRef.startsWith(SANDBOX_PREFIX)) return true;
        PartnerHttp.Response r = http.postJson(shopUrl("/orders/" + partnerRef + "/cancel.json"), "{}", headers());
        if (r.ok()) return true;
        if (r.status() == 400 || r.status() == 409 || r.status() == 422) return false; // already in production
        throw PartnerHttp.failure("Printify", r);
    }

    @Override
    public boolean listsVariants() {
        return true;
    }

    /**
     * The colours (and sizes) of the SKU's blueprint at its provider that have its print position.
     * A SKU without a provider or position fails with the choices, so the admin can complete it.
     */
    @Override
    public List<PartnerVariant> variants(String sku, String catalogue) {
        PrintifySku s = PrintifySku.parse(sku);
        if (s == null) {
            throw PrintPartnerException.permanent("Set this template's Printify SKU as blueprint/provider/position, e.g. 1446/99/front");
        }
        String bp = "/catalog/blueprints/" + s.blueprint();
        if (s.provider() == null) {
            PartnerHttp.Response r = http.get(url(bp + "/print_providers.json"), headers());
            if (!r.ok()) throw PartnerHttp.failure("Printify", r);
            throw PrintPartnerException.permanent("Add the provider and position to the SKU. Providers: "
                + PrintifyMapping.providerChoices(s.blueprint(), PrintifyMapping.read(r.body())));
        }
        String pp = bp + "/print_providers/" + s.provider();
        PartnerHttp.Response v = http.get(url(pp + "/variants.json?show-out-of-stock=0"), headers());
        if (!v.ok()) throw PartnerHttp.failure("Printify", v);
        PrintifySku withPosition = s.position() != null ? s : new PrintifySku(s.blueprint(), s.provider(), null, "\u0000");
        PartnerHttp.Response ship = http.get(url(pp + "/shipping.json"), headers());
        JsonNode shipping = ship.ok() ? PrintifyMapping.read(ship.body()) : PrintifyMapping.read("{}");
        return PrintifyMapping.parseVariants(withPosition, PrintifyMapping.read(v.body()), shipping);
    }

    /** A variant's cost in cents from the shop's products, or null when no product has it. */
    private Long cost(PrintifySku sku) {
        Map<String, Long> m = costs;
        Duration age = Duration.between(costsAt, clock.instant());
        // Reload hourly, or sooner (at most every 5 minutes) when a variant is missing: the admin may just have added a product.
        if (m == null || age.compareTo(COST_TTL) > 0 || (!m.containsKey(sku.costKey()) && age.toMinutes() >= 5)) {
            m = loadCosts();
        }
        return m.get(sku.costKey());
    }

    private synchronized Map<String, Long> loadCosts() {
        Map<String, Long> m = new HashMap<>();
        for (int page = 1; page <= 10; page++) {
            PartnerHttp.Response r = http.get(shopUrl("/products.json?limit=50&page=" + page), headers());
            if (!r.ok()) throw PartnerHttp.failure("Printify", r);
            JsonNode body = PrintifyMapping.read(r.body());
            PrintifyMapping.readCosts(body, m);
            if (body.path("last_page").asInt(1) <= page) break;
        }
        costs = m;
        costsAt = clock.instant();
        return m;
    }

    /** The order we created under this key, from the shop's recent orders, or null. */
    private String findByExternalId(String key, String label) {
        for (int page = 1; page <= 5; page++) {
            PartnerHttp.Response r = http.get(shopUrl("/orders.json?limit=50&page=" + page), headers());
            if (!r.ok()) return null;
            JsonNode body = PrintifyMapping.read(r.body());
            for (JsonNode o : body.path("data")) {
                if (key.equals(o.path("external_id").asText(null))
                    || Objects.equals(label, o.path("label").asText(null))
                    || key.equals(o.path("metadata").path("shop_order_id").asText(null))) {
                    return o.path("id").asText(null);
                }
            }
            if (body.path("last_page").asInt(1) <= page) break;
        }
        return null;
    }

    private String shop() {
        if (!configured()) throw PrintPartnerException.permanent("Printify is not configured");
        if (props.getShopId() != null && !props.getShopId().isBlank()) return props.getShopId().trim();
        String s = shopId;
        if (s != null) return s;
        PartnerHttp.Response r = http.get(url("/shops.json"), headers());
        if (!r.ok()) throw PartnerHttp.failure("Printify", r);
        JsonNode shops = PrintifyMapping.read(r.body());
        if (shops.size() != 1) {
            throw PrintPartnerException.permanent("The Printify account has " + shops.size()
                + " shops; set genesis.print-partners.printify.shop-id");
        }
        shopId = shops.get(0).path("id").asText();
        return shopId;
    }

    private Map<String, String> headers() {
        if (!configured()) throw PrintPartnerException.permanent("Printify is not configured");
        return Map.of("Authorization", "Bearer " + props.getApiKey(), "User-Agent", props.getUserAgent(),
            "Accept", "application/json");
    }

    private String shopUrl(String path) {
        return url("/shops/" + shop() + path);
    }

    private String url(String path) {
        String base = props.getBaseUrl();
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
    }
}
