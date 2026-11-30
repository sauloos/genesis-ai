package ai.genesisbrands.fulfilment.resources;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.LayoutRenderer;
import ai.genesisbrands.fulfilment.LayoutRenderer.Format;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.templates.TemplateSpecValidator;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A client's resource: a derived asset set up on a print template, taken from options through a
 * proof and a quote to an order. Every method takes the signed-in {@code clientRef} and finds the
 * resource only under it (a stranger's id reads as 404), and brand tokens always come from the
 * server. Status moves {@code DRAFT → PROOF_READY → APPROVED → ORDERED}; changing options after a
 * proof sends it back to DRAFT and withdraws the approval. Rendering is optional: without a
 * {@link LayoutRenderer} bean, proof calls answer 503.
 */
@Service
public class ResourceService {

    private static final Logger log = LoggerFactory.getLogger(ResourceService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Option keys the client may set. */
    private static final Set<String> KNOWN = Set.of("size", "stock", "colour", "quantity", "rush");
    static final String PROOF_PNG = "proof-png";
    static final String PROOF_PDF = "proof-pdf";

    private final ClientResourceRepository resources;
    private final ClientAssetRepository assets;
    private final PrintTemplateRepository templates;
    private final ShippingAddressRepository addresses;
    private final ClientAssetStore store;
    private final PricingService pricing;
    private final PrintOrderService orders;
    private final ResourceBrandTokens brand;
    private final ObjectProvider<LayoutRenderer> renderer;

    /** Tags new rows with the client's active workspace; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWorkspaceScope(ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope) {
        this.workspaceScope = workspaceScope;
    }

    private String activeWorkspace(String clientRef) {
        return workspaceScope == null ? null : workspaceScope.activeId(clientRef);
    }

    public ResourceService(ClientResourceRepository resources, ClientAssetRepository assets,
                           PrintTemplateRepository templates, ShippingAddressRepository addresses,
                           ClientAssetStore store, PricingService pricing, PrintOrderService orders,
                           ResourceBrandTokens brand, ObjectProvider<LayoutRenderer> renderer) {
        this.resources = resources;
        this.assets = assets;
        this.templates = templates;
        this.addresses = addresses;
        this.store = store;
        this.pricing = pricing;
        this.orders = orders;
        this.brand = brand;
        this.renderer = renderer;
    }

    /** A rendered proof file. */
    public record ProofFile(String mime, byte[] bytes) {}

    // ------------------------------------------------------------ read

    public List<ClientResource> list(String clientRef) {
        return resources.findByClientRefOrderByCreatedAtDesc(clientRef);
    }

    public ClientResource get(String clientRef, String id) {
        return resources.findByIdAndClientRef(id == null ? "" : id, clientRef)
            .orElseThrow(() -> OrderException.notFound("Resource not found."));
    }

    public PrintTemplate templateOf(ClientResource r) {
        return templates.findById(r.getTemplateId()).orElseThrow(() -> OrderException.notFound("Template not found."));
    }

    public boolean renderingAvailable() {
        return renderer.getIfAvailable() != null;
    }

    // ------------------------------------------------------------ create and options

    public ClientResource create(String clientRef, String assetId, String templateId) {
        if (assetId == null || assetId.isBlank() || templateId == null || templateId.isBlank()) {
            throw OrderException.invalid("An asset and a template are required.");
        }
        ClientAsset asset = assets.findByIdAndClientRef(assetId, clientRef)
            .orElseThrow(() -> OrderException.notFound("Asset not found."));
        PrintTemplate t = templates.findById(templateId).filter(PrintTemplate::isActive)
            .orElseThrow(() -> OrderException.notFound("Template not found."));
        if (t.isDigitalOnly()) throw OrderException.invalid("That template is digital only and cannot be printed.");
        ClientResource r = new ClientResource();
        r.setClientRef(clientRef);
        r.setAssetId(asset.getId());
        r.setTemplateId(t.getId());
        r.setOptionsJson("{}");
        r.setStatus(ClientResource.DRAFT);
        r.setWorkspaceId(asset.getWorkspaceId() != null ? asset.getWorkspaceId() : activeWorkspace(clientRef));
        return resources.save(r);
    }

    public ClientResource setOptions(String clientRef, String id, Map<String, Object> options) {
        ClientResource r = get(clientRef, id);
        if (ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("This item has been ordered and can no longer be changed.");
        }
        Map<String, Object> clean = validateOptions(templateOf(r), options);
        r.setOptionsJson(write(clean));
        r.setStatus(ClientResource.DRAFT);
        r.setProofApprovedAt(null);
        r = resources.save(r);
        dropProofs(clientRef, id);
        return r;
    }

    /** Checks each option against the template's optionsSchema; returns the cleaned map. */
    static Map<String, Object> validateOptions(PrintTemplate t, Map<String, Object> options) {
        Map<String, Object> in = options == null ? Map.of() : options;
        JsonNode schema = parseSchema(t.getOptionsSchemaJson());
        List<String> problems = new ArrayList<>();
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : in.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (!KNOWN.contains(k)) { problems.add("Unknown option '" + k + "'."); continue; }
            if (v == null) continue;
            switch (k) {
                case "size", "stock", "colour" -> {
                    String list = k.equals("size") ? "sizes" : k.equals("stock") ? "stocks" : "colours";
                    boolean ok = false;
                    JsonNode arr = schema.get(list);
                    if (arr != null && arr.isArray()) {
                        for (JsonNode o : arr) if (o.path("key").asText("").equals(String.valueOf(v))) ok = true;
                    }
                    if (!ok) problems.add("'" + v + "' is not an available " + k + ".");
                    else out.put(k, String.valueOf(v));
                }
                case "quantity" -> {
                    if (!(v instanceof Number n) || n.doubleValue() != Math.floor(n.doubleValue()) || n.intValue() < 1 || n.intValue() > 100000) {
                        problems.add("Quantity must be a whole number of at least 1.");
                    } else {
                        out.put(k, n.intValue());
                    }
                }
                case "rush" -> {
                    if (!(v instanceof Boolean)) problems.add("Rush must be true or false.");
                    else out.put(k, v);
                }
                default -> { }
            }
        }
        if (!problems.isEmpty()) throw OrderException.invalid(String.join(" ", problems));
        return out;
    }

    private static JsonNode parseSchema(String text) {
        try {
            if (text == null || text.isBlank() || !TemplateSpecValidator.validateOptionsSchema(text).isEmpty()) {
                return JSON.createObjectNode();
            }
            return JSON.readTree(text);
        } catch (Exception e) {
            return JSON.createObjectNode();
        }
    }

    // ------------------------------------------------------------ proof

    /**
     * The proof, rendered once and stored so what the client approves is what they saw. A first
     * proof moves DRAFT to PROOF_READY.
     *
     * @throws OrderException 503 when no renderer is installed
     */
    public ProofFile proof(String clientRef, String id, Format format) {
        if (format != Format.PNG && format != Format.PDF) throw OrderException.invalid("Proof formats are PNG and PDF.");
        ClientResource r = get(clientRef, id);
        String formatKey = format == Format.PNG ? PROOF_PNG : PROOF_PDF;
        String mime = format == Format.PNG ? "image/png" : "application/pdf";
        byte[] bytes = null;
        try {
            bytes = store.get(clientRef, ClientAssetStore.keyFor(clientRef, r.getId(), formatKey));
        } catch (Exception ignored) { /* not rendered yet */ }
        if (bytes == null || bytes.length == 0) {
            LayoutRenderer rr = renderer.getIfAvailable();
            if (rr == null) throw new OrderException(503, "Rendering is not available right now.");
            PrintTemplate t = templateOf(r);
            try {
                var out = rr.render(new LayoutRenderer.RenderRequest(t, brand.forClient(clientRef), optionsOf(r), format, true));
                bytes = out.bytes();
                mime = out.mime();
                store.put(clientRef, r.getId(), formatKey, bytes);
            } catch (IllegalArgumentException e) {
                throw OrderException.invalid(e.getMessage());
            } catch (Exception e) {
                log.warn("Proof render failed for resource {}: {}", r.getId(), e.getMessage());
                throw new OrderException(502, "The proof could not be made. Please try again.");
            }
        }
        if (ClientResource.DRAFT.equals(r.getStatus())) {
            r.setStatus(ClientResource.PROOF_READY);
            resources.save(r);
        }
        return new ProofFile(mime, bytes);
    }

    public ClientResource approveProof(String clientRef, String id) {
        ClientResource r = get(clientRef, id);
        if (ClientResource.APPROVED.equals(r.getStatus())) return r;
        if (!ClientResource.PROOF_READY.equals(r.getStatus())) {
            throw OrderException.conflict("Look at the proof before approving it.");
        }
        r.setStatus(ClientResource.APPROVED);
        r.setProofApprovedAt(Instant.now());
        return resources.save(r);
    }

    // ------------------------------------------------------------ quote and order

    /**
     * Prices the resource (a persisted quote, 30 minute expiry). Quantity defaults to the option,
     * then 1; country to the client's default address, then "US".
     */
    public Quote quote(String clientRef, String id, Integer quantity, String country) {
        ClientResource r = get(clientRef, id);
        int qty = quantity != null ? quantity : (optionsOf(r).get("quantity") instanceof Number n ? n.intValue() : 1);
        if (qty < 1) throw OrderException.invalid("Quantity must be at least 1.");
        String cc = country != null && country.trim().length() == 2 ? country.trim().toUpperCase()
            : addresses.findByClientRefOrderByCreatedAtAsc(clientRef).stream()
                .filter(a -> a.isDefaultAddress()).map(a -> a.getCountry()).findFirst().orElse("US");
        try {
            return pricing.quote(r, qty, cc);
        } catch (IllegalArgumentException e) {
            throw OrderException.invalid(e.getMessage());
        }
    }

    /** Places the order through {@link PrintOrderService}; the quote must be for this resource. */
    public PrintOrder order(String clientRef, String id, String quoteId, String shippingAddressId, String idempotencyKey) {
        ClientResource r = get(clientRef, id);
        Quote q = pricing.findQuote(quoteId == null ? "" : quoteId)
            .orElseThrow(() -> OrderException.notFound("That quote is no longer available."));
        if (q.lines() == null || q.lines().stream().noneMatch(l -> r.getId().equals(l.resourceId()))) {
            throw OrderException.invalid("That quote is for a different item.");
        }
        if (!ClientResource.APPROVED.equals(r.getStatus()) && !ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("Approve the proof before ordering.");
        }
        return orders.place(clientRef, quoteId, true, idempotencyKey, shippingAddressId);
    }

    // ------------------------------------------------------------ helpers

    public Map<String, Object> optionsOf(ClientResource r) {
        try {
            if (r.getOptionsJson() == null || r.getOptionsJson().isBlank()) return new LinkedHashMap<>();
            return JSON.readValue(r.getOptionsJson(), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private void dropProofs(String clientRef, String id) {
        for (String f : List.of(PROOF_PNG, PROOF_PDF)) {
            try {
                store.delete(clientRef, ClientAssetStore.keyFor(clientRef, id, f));
            } catch (Exception ignored) { /* nothing stored */ }
        }
    }

    private static String write(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw OrderException.invalid("Options could not be saved.");
        }
    }
}
