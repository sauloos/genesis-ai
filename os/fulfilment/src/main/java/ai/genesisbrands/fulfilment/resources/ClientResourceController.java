package ai.genesisbrands.fulfilment.resources;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.LayoutRenderer.Format;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.credit.PrintCreditService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The signed-in client's resources (a design set up on a print template). The client is always
 * the session's own user, nothing in a request names another, and brand tokens are never read
 * from a request. Responses carry no partner name, SKU or cost.
 */
@RestController
@RequestMapping("/api/client/resources")
public class ClientResourceController {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ResourceService service;
    private final ClientAuthHelper clientAuth;

    private final ObjectProvider<PrintCreditService> credit;

    public ClientResourceController(ResourceService service, ClientAuthHelper clientAuth,
                                    ObjectProvider<PrintCreditService> credit) {
        this.service = service;
        this.clientAuth = clientAuth;
        this.credit = credit;
    }

    public record ResourceView(String id, String assetId, String templateId, String templateName, String category,
                               Map<String, Object> options, Map<String, Object> optionChoices, String status,
                               Instant proofApprovedAt, boolean renderingAvailable, Instant createdAt) {}

    public record CreateBody(String assetId, String templateId) {}

    public record QuoteBody(Integer quantity, String country) {}

    public record OrderBody(String quoteId, String shippingAddressId, String idempotencyKey) {}

    public record QuoteView(String id, Instant expiresAt, BigDecimal shipping, BigDecimal tax, BigDecimal total,
                            String currency, BigDecimal unitPrice, BigDecimal lineTotal, int quantity,
                            int freeUnits, BigDecimal credit, BigDecimal due) {}

    public record OrderView(String orderId, String status, String currency, BigDecimal total, Instant holdUntil,
                            BigDecimal creditApplied) {}

    public record DesignBody(String templateId) {}

    /** Credit in one currency; {@code expiresAt} is when the soonest part of it lapses (null = never). */
    public record CreditView(BigDecimal amount, String currency, Instant expiresAt) {}

    /**
     * What designing and printing cost the client right now: designs left this month (null when
     * unlimited) and their print credit.
     */
    public record AllowanceView(Long designsRemaining, Integer designsPerMonth, boolean enforced, List<CreditView> credit) {}

    @GetMapping
    public List<ResourceView> list(HttpServletRequest req) {
        return service.list(clientId(req)).stream().map(this::view).toList();
    }

    @PostMapping
    public ResourceView create(@RequestBody CreateBody body, HttpServletRequest req) {
        return view(service.create(clientId(req), body.assetId(), body.templateId()));
    }

    /** Designs a catalogue product in the client's brand, using one design from the monthly allowance. */
    @PostMapping("/design")
    public ResourceView design(@RequestBody DesignBody body, HttpServletRequest req) {
        return view(service.createFromTemplate(clientId(req), body == null ? null : body.templateId()));
    }

    @GetMapping("/allowance")
    public AllowanceView allowance(HttpServletRequest req) {
        String client = clientId(req);
        var a = service.allowance(client);
        PrintCreditService c = credit.getIfAvailable();
        List<CreditView> credits = c == null ? List.of()
            : c.balances(client).stream().map(b -> new CreditView(b.amount(), b.currency(), b.nextExpiry())).toList();
        return a.map(x -> new AllowanceView(x.remaining(), x.perMonth(), x.enforced(), credits))
            .orElseGet(() -> new AllowanceView(null, null, false, credits));
    }

    @GetMapping("/{id}")
    public ResourceView get(@PathVariable String id, HttpServletRequest req) {
        return view(service.get(clientId(req), id));
    }

    @PatchMapping("/{id}")
    public ResourceView options(@PathVariable String id, @RequestBody Map<String, Object> options, HttpServletRequest req) {
        return view(service.setOptions(clientId(req), id, options));
    }

    /** The proof image ({@code format=png}, default) or PDF. 503 when rendering is not installed. */
    @GetMapping("/{id}/proof")
    public ResponseEntity<byte[]> proof(@PathVariable String id, @RequestParam(defaultValue = "png") String format,
                                        HttpServletRequest req) {
        Format f = "pdf".equalsIgnoreCase(format) ? Format.PDF : Format.PNG;
        var file = service.proof(clientId(req), id, f);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.mime()))
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"proof." + (f == Format.PDF ? "pdf" : "png") + "\"")
            .body(file.bytes());
    }

    @PostMapping("/{id}/quote")
    public QuoteView quote(@PathVariable String id, @RequestBody(required = false) QuoteBody body, HttpServletRequest req) {
        Quote q = service.quote(clientId(req), id, body == null ? null : body.quantity(), body == null ? null : body.country());
        var line = q.lines().stream().filter(l -> id.equals(l.resourceId())).findFirst().orElse(q.lines().get(0));
        String client = clientId(req);
        PrintCreditService c = credit.getIfAvailable();
        BigDecimal available = c == null ? BigDecimal.ZERO : c.balance(client, q.currency()).amount();
        BigDecimal applied = available.min(q.total()).max(BigDecimal.ZERO);
        return new QuoteView(q.id(), q.expiresAt(), q.shipping(), q.tax(), q.total(), q.currency(),
            line.unitPrice(), line.lineTotal(), line.quantity(), line.freeUnits(), applied, q.total().subtract(applied));
    }

    @PostMapping("/{id}/approve-proof")
    public ResourceView approve(@PathVariable String id, HttpServletRequest req) {
        return view(service.approveProof(clientId(req), id));
    }

    @PostMapping("/{id}/order")
    public OrderView order(@PathVariable String id, @RequestBody OrderBody body, HttpServletRequest req) {
        PrintOrder o = service.order(clientId(req), id, body.quoteId(), body.shippingAddressId(), body.idempotencyKey());
        return new OrderView(o.getId(), o.getStatus(), o.getCurrency(), o.getTotal(), o.getHoldUntil(), o.getCreditApplied());
    }

    // ------------------------------------------------------------ helpers

    private ResourceView view(ClientResource r) {
        PrintTemplate t = service.templateOf(r);
        return new ResourceView(r.getId(), r.getAssetId(), r.getTemplateId(), t.getName(), t.getCategory(),
            service.optionsOf(r), service.choicesFor(t), r.getStatus(), r.getProofApprovedAt(),
            service.renderingAvailable(), r.getCreatedAt());
    }

    /** The choices a client may pick, from the template schema: sizes/stocks/colours as {key,label}, quantityTiers. */
    public static Map<String, Object> choices(String schema) {
        return choices(schema, null);
    }

    /** As {@link #choices(String)}, keeping only the colours in {@code colours} when it is not null. */
    public static Map<String, Object> choices(String schema, java.util.Set<String> colours) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (schema == null || schema.isBlank()) return out;
        try {
            JsonNode root = JSON.readTree(schema);
            for (String list : List.of("sizes", "stocks", "colours")) {
                JsonNode arr = root.get(list);
                if (arr == null || !arr.isArray()) continue;
                List<Map<String, String>> items = new ArrayList<>();
                for (JsonNode o : arr) {
                    String key = o.path("key").asText("");
                    if (colours != null && list.equals("colours") && !colours.contains(key)) continue;
                    items.add(Map.of("key", key, "label", o.path("label").asText(key)));
                }
                out.put(list, items);
            }
            JsonNode tiers = root.get("quantityTiers");
            if (tiers != null && tiers.isArray()) {
                List<Integer> q = new ArrayList<>();
                tiers.forEach(n -> q.add(n.asInt()));
                out.put("quantityTiers", q);
            }
        } catch (Exception ignored) { /* no choices */ }
        return out;
    }

    private String clientId(HttpServletRequest req) {
        return clientAuth.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }

    @ExceptionHandler(OrderException.class)
    public ResponseEntity<Map<String, String>> refused(OrderException e) {
        return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
    }
}
