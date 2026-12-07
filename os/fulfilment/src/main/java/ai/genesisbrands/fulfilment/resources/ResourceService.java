package ai.genesisbrands.fulfilment.resources;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.DesignAllowance;
import ai.genesisbrands.fulfilment.LayoutRenderer;
import ai.genesisbrands.fulfilment.templates.AcceptedKinds;
import ai.genesisbrands.fulfilment.LayoutRenderer.Format;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.render.Decorations;
import ai.genesisbrands.fulfilment.render.LogoTone;
import ai.genesisbrands.fulfilment.routing.PartnerVariants;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.fulfilment.templates.TemplateSpecValidator;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    private static final Set<String> KNOWN = Set.of("size", "stock", "colour", "colours", "quantity", "rush", Decorations.OPTION, LogoTone.OPTION);
    /** Option keys a starter kit sets on a resource it pre-designs; kept across option changes. */
    private static final List<String> PERK_KEYS = List.of("kitItemId", "freeQty");
    static final String PROOF_PNG = "proof-png";
    static final String PROOF_PDF = "proof-pdf";
    /** Print-quality file of a resource with no source asset, rendered when its proof is approved. */
    public static final String PRINT_PDF = "print-pdf";
    public static final String PRINT_PNG = "print-png";

    private final ClientResourceRepository resources;
    private final ClientAssetRepository assets;
    private final PrintTemplateRepository templates;
    private final ShippingAddressRepository addresses;
    private final ClientAssetStore store;
    private final PricingService pricing;
    private final PrintOrderService orders;
    private final ResourceBrandTokens brand;
    private final ObjectProvider<LayoutRenderer> renderer;
    private ObjectProvider<PrintPartner> partners;

    /** Optional: without partners every listed colour stays on offer. */
    @Autowired(required = false)
    void setPartners(ObjectProvider<PrintPartner> partners) {
        this.partners = partners;
    }

    /**
     * The colour keys a configured partner can make for this template, or empty when no partner
     * has stored colours for it (then every colour in the schema is on offer).
     */
    public Optional<Set<String>> offeredColours(PrintTemplate t) {
        if (partners == null) return Optional.empty();
        List<String> ids = partners.orderedStream().filter(PrintPartner::configured).map(PrintPartner::partnerId).toList();
        return PartnerVariants.offeredColours(t, ids);
    }

    /** What a client may pick for this template: the schema's choices, less colours nobody can make. */
    public Map<String, Object> choicesFor(PrintTemplate t) {
        Map<String, Object> out = ClientResourceController.choices(t.getOptionsSchemaJson(), offeredColours(t).orElse(null));
        // Embroidered or printed, when the partners make it more than one way.
        List<Map<String, Object>> decorations = Decorations.choices(t.getPrintSpecJson());
        if (!decorations.isEmpty()) out.put("decorations", decorations);
        return out;
    }

    /** Tags new rows with the client's active workspace; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWorkspaceScope(ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope) {
        this.workspaceScope = workspaceScope;
    }

    private DesignAllowance designAllowance;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDesignAllowance(DesignAllowance designAllowance) {
        this.designAllowance = designAllowance;
    }

    /** Pins each new product's usage links to the Brand kit; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.products.ProductService products;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProducts(ai.genesisbrands.fulfilment.products.ProductService products) {
        this.products = products;
    }

    private ClientResource pinned(ClientResource r) {
        if (products != null) products.pinUsages(r);
        return r;
    }

    /** A product the client can still change or order: not retired. */
    private ClientResource live(String clientRef, String id) {
        ClientResource r = get(clientRef, id);
        if (r.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it to change or order it.");
        return r;
    }

    private String activeWorkspace(String clientRef) {
        return workspaceScope == null ? null : workspaceScope.activeId(clientRef);
    }

    private ai.genesisbrands.fulfilment.orders.PreparedPrintFiles prepared;

    /** Optional: refuses a file that cannot be made into the product (a book with too many pages). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPreparedPrintFiles(ai.genesisbrands.fulfilment.orders.PreparedPrintFiles prepared) {
        this.prepared = prepared;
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

    /** Plain client language: shown as-is by the studio, so it never says "asset" or "resource". */
    static final String ASSET_MISSING = "We could not find that file in your brand kit. Refresh the page and try again.";

    public ClientResource create(String clientRef, String assetId, String templateId) {
        if (assetId == null || assetId.isBlank() || templateId == null || templateId.isBlank()) {
            throw OrderException.invalid("Choose a file and a product first.");
        }
        ClientAsset asset = assets.findByIdAndClientRef(assetId, clientRef)
            .orElseThrow(() -> OrderException.notFound(ASSET_MISSING));
        PrintTemplate t = templates.findById(templateId).filter(PrintTemplate::isActive)
            .orElseThrow(() -> OrderException.notFound("Template not found."));
        if (t.isDigitalOnly()) throw OrderException.invalid("That template is digital only and cannot be printed.");
        if (!AcceptedKinds.allows(t, asset.getKind(), templates.findByActiveTrueOrderByCategoryAscNameAsc())) {
            throw OrderException.invalid("That file cannot go on this product. Choose another product.");
        }
        if (prepared != null) {
            try {
                prepared.check(clientRef, asset.getId(), t);
            } catch (IllegalArgumentException e) {
                throw OrderException.invalid(e.getMessage());
            }
        }
        ClientResource r = new ClientResource();
        r.setClientRef(clientRef);
        r.setAssetId(asset.getId());
        r.setTemplateId(t.getId());
        r.setOptionsJson("{}");
        r.setStatus(ClientResource.DRAFT);
        r.setWorkspaceId(asset.getWorkspaceId() != null ? asset.getWorkspaceId() : activeWorkspace(clientRef));
        return pinned(resources.save(r));
    }

    /** What designing one more product costs the client: their monthly design quota. Empty = unlimited. */
    public Optional<DesignAllowance.Allowance> allowance(String clientRef) {
        DesignAllowance a = designAllowance;
        if (a == null) return Optional.empty();
        try {
            return a.allowance(clientRef);
        } catch (RuntimeException e) {
            log.warn("Could not read a design allowance: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Designs a product from the catalogue for the client: a new resource on {@code templateId},
     * dressed in the client's brand, using one design from their monthly allowance. Refused with
     * 429 when the allowance is spent.
     */
    public ClientResource createFromTemplate(String clientRef, String templateId) {
        if (templateId == null || templateId.isBlank()) throw OrderException.invalid("Choose a product to design.");
        PrintTemplate t = templates.findById(templateId).filter(PrintTemplate::isActive)
            .orElseThrow(() -> OrderException.notFound("Template not found."));
        if (t.isDigitalOnly()) throw OrderException.invalid("That template is digital only and cannot be printed.");
        if (AcceptedKinds.printsAsIs(t)) {
            throw OrderException.invalid("This product is printed from a finished file. Open the file in your Brand kit and choose Use it on.");
        }
        useDesignRound(clientRef);
        ClientResource r = new ClientResource();
        r.setClientRef(clientRef);
        r.setTemplateId(t.getId());
        r.setOptionsJson("{}");
        r.setStatus(ClientResource.DRAFT);
        r.setWorkspaceId(activeWorkspace(clientRef));
        return pinned(resources.save(r));
    }

    /**
     * Uses one design round from the client's monthly allowance (a new design or a round of
     * changes). Refused with 429 when none are left; free when designs are not limited.
     */
    public void useDesignRound(String clientRef) {
        if (designAllowance == null) return;
        try {
            designAllowance.consume(clientRef);
        } catch (IllegalStateException e) {
            throw new OrderException(429, e.getMessage());
        }
    }

    /** Refuses with 429 before any work is done when the client has no design rounds left. */
    public void requireDesignRound(String clientRef) {
        allowance(clientRef).filter(a -> a.enforced() && a.remaining() <= 0).ifPresent(a -> {
            throw new OrderException(429, "You have used this month's " + a.perMonth() + " designs.");
        });
    }

    /**
     * Puts new artwork on a product (a round of changes): it goes back to DRAFT, the approval is
     * withdrawn and old proofs are dropped. Refused once ordered or retired.
     */
    public ClientResource replaceArtwork(String clientRef, String id, String assetId) {
        ClientResource r = live(clientRef, id);
        if (ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("This item has been ordered and can no longer be changed.");
        }
        ClientAsset replacement = assets.findByIdAndClientRef(assetId == null ? "" : assetId, clientRef)
            .orElseThrow(() -> OrderException.notFound(ASSET_MISSING));
        PrintTemplate t = r.getTemplateId() == null ? null : templates.findById(r.getTemplateId()).orElse(null);
        if (t != null && !AcceptedKinds.allows(t, replacement.getKind(), templates.findByActiveTrueOrderByCategoryAscNameAsc())) {
            throw OrderException.invalid("That file cannot go on this product. Choose another product.");
        }
        r.setAssetId(assetId);
        r.setStatus(ClientResource.DRAFT);
        r.setProofApprovedAt(null);
        r = resources.save(r);
        dropProofs(clientRef, id);
        return pinned(r);
    }

    public ClientResource setOptions(String clientRef, String id, Map<String, Object> options) {
        return setOptions(clientRef, id, options, false);
    }

    /**
     * Sets the options. A new decoration whose layout limits differ (embroidered to printed) on a
     * product with its own design is refused unless {@code redesigned}: the design was made for the
     * old limits, so it must be designed again first ({@code ProductDrafts.redecorate}).
     */
    public ClientResource setOptions(String clientRef, String id, Map<String, Object> options, boolean redesigned) {
        ClientResource r = live(clientRef, id);
        if (ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("This item has been ordered and can no longer be changed.");
        }
        Map<String, Object> in = options == null ? new LinkedHashMap<>() : new LinkedHashMap<>(options);
        PERK_KEYS.forEach(in::remove); // the server set these; a client echoing them back is not an error
        PrintTemplate template = templateOf(r);
        Map<String, Object> clean = validateOptions(template, in);
        Optional<Set<String>> offered = offeredColours(template);
        Object colour = clean.get("colour");
        if (colour != null && offered.map(c -> !c.contains(colour)).orElse(false)) {
            throw OrderException.invalid("'" + colour + "' is not an available colour.");
        }
        if (clean.get("colours") instanceof List<?> buyerColours) {
            for (Object c : buyerColours) {
                if (offered.map(o -> !o.contains(c)).orElse(false)) {
                    throw OrderException.invalid("'" + c + "' is not an available colour.");
                }
            }
            if (colour == null) clean.put("colour", buyerColours.get(0));
            else if (!buyerColours.contains(colour)) {
                throw OrderException.invalid("The default colour must be one of the colours a buyer can choose.");
            }
        }
        Map<String, Object> before = optionsOf(r);
        // Options sent without a decoration keep the one the product has (older callers never send it).
        if (!in.containsKey(Decorations.OPTION) && before.get(Decorations.OPTION) != null) {
            clean.put(Decorations.OPTION, before.get(Decorations.OPTION));
        }
        // The logo colour is changed on its own (Review step); other option saves keep it.
        if (!in.containsKey(LogoTone.OPTION) && before.get(LogoTone.OPTION) != null) {
            clean.put(LogoTone.OPTION, before.get(LogoTone.OPTION));
        }
        if (!redesigned && r.getAssetId() != null && needsRedesign(template, before, clean)) {
            throw OrderException.conflict("This decoration has different limits, so the design must be made again for it. "
                + "Change it from the product's Options step.");
        }
        for (String k : PERK_KEYS) if (before.get(k) != null) clean.put(k, before.get(k));
        r.setOptionsJson(write(clean));
        if (sameProduct(withDefaultDecoration(template, before), withDefaultDecoration(template, clean))) return resources.save(r);
        r.setStatus(ClientResource.DRAFT);
        r.setProofApprovedAt(null);
        r = resources.save(r);
        dropProofs(clientRef, id);
        return r;
    }

    /** The options a basket line may choose for itself: they are picked at order and keep the approved design. */
    public static final List<String> LINE_OPTION_KEYS = List.of("size", "colour", "rush");

    /**
     * Checks a basket line's own options against the product: only {@link #LINE_OPTION_KEYS}, each
     * one the template offers, and none that would change the approved design (a colour must be one
     * of the colours the product was approved on). Returns the cleaned options, sorted by key.
     */
    public Map<String, Object> lineOptions(ClientResource r, Map<String, Object> requested) {
        java.util.TreeMap<String, Object> out = new java.util.TreeMap<>();
        if (requested == null || requested.isEmpty()) return out;
        for (String k : requested.keySet()) {
            if (!LINE_OPTION_KEYS.contains(k)) {
                throw OrderException.invalid("Only the size, colour and rush delivery can be chosen in the basket.");
            }
        }
        PrintTemplate template = templateOf(r);
        Map<String, Object> clean = validateOptions(template, requested);
        Object colour = clean.get("colour");
        if (colour != null && offeredColours(template).map(c -> !c.contains(colour)).orElse(false)) {
            throw OrderException.invalid("'" + colour + "' is not an available colour.");
        }
        Map<String, Object> before = optionsOf(r);
        Map<String, Object> merged = new LinkedHashMap<>(before);
        merged.putAll(clean);
        if (!sameProduct(withDefaultDecoration(template, before), withDefaultDecoration(template, merged))) {
            throw OrderException.invalid("That choice changes the design. Change it on the product, then approve its proof again.");
        }
        out.putAll(clean);
        return out;
    }

    /** The options that make a different product (Options step); the rest are picked at order. */
    static final List<String> DEFINING = List.of("colour", "stock", Decorations.OPTION);

    /** The options with the default decoration filled in, so "none picked" and "the default" compare equal. */
    static Map<String, Object> withDefaultDecoration(PrintTemplate t, Map<String, Object> options) {
        String dk = Decorations.defaultKey(t.getPrintSpecJson());
        if (dk == null || options.get(Decorations.OPTION) != null) return options;
        Map<String, Object> out = new LinkedHashMap<>(options);
        out.put(Decorations.OPTION, dk);
        return out;
    }

    /** True when moving between these options changes the decoration's layout limits. */
    static boolean needsRedesign(PrintTemplate t, Map<String, Object> before, Map<String, Object> after) {
        if (Decorations.offered(t.getPrintSpecJson()).isEmpty()) return false;
        return Decorations.limitsDiffer(t.getPrintSpecJson(), before.get(Decorations.OPTION), after.get(Decorations.OPTION));
    }

    /**
     * Whether new options keep the approved design. Size, quantity and rush are chosen at order and
     * never change the printed design; a new material does. A product with {@code colours} (the
     * buyer chooses) was approved on each of them, so a pick inside that list keeps the approval;
     * changing the list itself, or a fixed product's colour, needs approving again.
     */
    static boolean sameProduct(Map<String, Object> before, Map<String, Object> after) {
        if (!java.util.Objects.equals(str(before.get("stock")), str(after.get("stock")))) return false;
        if (!java.util.Objects.equals(str(before.get(Decorations.OPTION)), str(after.get(Decorations.OPTION)))) return false;
        if (!LogoTone.Setting.of(before.get(LogoTone.OPTION)).equals(LogoTone.Setting.of(after.get(LogoTone.OPTION)))) {
            return false;
        }
        Set<String> was = colourSet(before.get("colours"));
        Set<String> now = colourSet(after.get("colours"));
        if (!was.equals(now)) return false;
        String from = str(before.get("colour"));
        String to = str(after.get("colour"));
        if (java.util.Objects.equals(from, to)) return true;
        return !now.isEmpty() && now.contains(from) && now.contains(to);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Set<String> colourSet(Object o) {
        if (!(o instanceof List<?> l)) return Set.of();
        Set<String> out = new java.util.HashSet<>();
        for (Object x : l) if (x != null) out.add(String.valueOf(x));
        return out;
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
                case "colours" -> {
                    // The colours a buyer may choose at order; fewer than two means the colour is fixed.
                    if (!(v instanceof List<?> l)) { problems.add("Colours must be a list."); continue; }
                    JsonNode arr = schema.get("colours");
                    Set<String> keys = new java.util.HashSet<>();
                    if (arr != null && arr.isArray()) for (JsonNode o : arr) keys.add(o.path("key").asText(""));
                    List<String> picked = new ArrayList<>();
                    for (Object c : l) {
                        String s = String.valueOf(c);
                        if (!keys.contains(s)) problems.add("'" + s + "' is not an available colour.");
                        else if (!picked.contains(s)) picked.add(s);
                    }
                    if (picked.size() > 1) out.put(k, picked);
                }
                case "quantity" -> {
                    if (!(v instanceof Number n) || n.doubleValue() != Math.floor(n.doubleValue()) || n.intValue() < 1 || n.intValue() > 100000) {
                        problems.add("Quantity must be a whole number of at least 1.");
                    } else {
                        out.put(k, n.intValue());
                    }
                }
                case Decorations.OPTION -> {
                    // Only a decoration the template offers; the default needs no entry.
                    String key = String.valueOf(v).trim();
                    if (key.isEmpty()) continue;
                    if (Decorations.offered(t.getPrintSpecJson()).stream().noneMatch(o -> o.key().equals(key))) {
                        problems.add("'" + key + "' is not an available decoration.");
                    } else {
                        out.put(k, key);
                    }
                }
                case LogoTone.OPTION -> {
                    // {all: auto|brand|dark|light, colours: {colourKey: brand|dark|light}}
                    if (!(v instanceof Map<?, ?> m)) { problems.add("Logo colour must be an object."); continue; }
                    Object all = m.get("all");
                    if (all != null && !LogoTone.AUTO.equals(all) && !LogoTone.isTone(all)) {
                        problems.add("'" + all + "' is not a logo colour.");
                        continue;
                    }
                    JsonNode arr = schema.get("colours");
                    Set<String> keys = new java.util.HashSet<>();
                    if (arr != null && arr.isArray()) for (JsonNode o : arr) keys.add(o.path("key").asText(""));
                    Map<String, String> per = new LinkedHashMap<>();
                    if (m.get("colours") instanceof Map<?, ?> cs) {
                        for (Map.Entry<?, ?> c : cs.entrySet()) {
                            String ck = String.valueOf(c.getKey());
                            if (!keys.contains(ck)) problems.add("'" + ck + "' is not an available colour.");
                            else if (!LogoTone.isTone(c.getValue())) problems.add("'" + c.getValue() + "' is not a logo colour.");
                            else per.put(ck, String.valueOf(c.getValue()));
                        }
                    } else if (m.get("colours") != null) {
                        problems.add("Logo colours per colour must be an object.");
                    }
                    LogoTone.Setting set = new LogoTone.Setting(all == null ? null : String.valueOf(all), per);
                    if (!set.isDefault()) out.put(k, set.toMap());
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
        ProofFile file = rendered(clientRef, r, format);
        if (ClientResource.DRAFT.equals(r.getStatus())) {
            r.setStatus(ClientResource.PROOF_READY);
            resources.save(r);
        }
        return file;
    }

    /**
     * The picture of a product with no artwork of its own (laid out from the Brand kit): the same
     * stored proof image, but looking at it does not make the draft ready.
     */
    public ProofFile preview(String clientRef, String id) {
        return rendered(clientRef, get(clientRef, id), Format.PNG);
    }

    private ProofFile rendered(String clientRef, ClientResource r, Format format) {
        String formatKey = format == Format.PNG ? PROOF_PNG : PROOF_PDF;
        String mime = format == Format.PNG ? "image/png" : "application/pdf";
        byte[] bytes = null;
        try {
            bytes = store.get(clientRef, ClientAssetStore.keyFor(clientRef, r.getId(), formatKey));
        } catch (Exception ignored) { /* not rendered yet */ }
        if ((bytes == null || bytes.length == 0) && r.getAssetId() != null && AcceptedKinds.printsAsIs(templateOf(r))) {
            // Printed from the client's own finished file: the proof is that file, as it is.
            ProofFile own = ownFile(clientRef, r, format);
            if (own != null) return own;
        }
        if (bytes == null || bytes.length == 0) {
            LayoutRenderer rr = renderer.getIfAvailable();
            if (rr == null) throw new OrderException(503, "Rendering is not available right now.");
            PrintTemplate t = templateOf(r);
            try {
                var out = rr.render(new LayoutRenderer.RenderRequest(t, brand.forClient(clientRef), optionsOf(r), format, true,
                    contentOf(clientRef, r)));
                bytes = out.bytes();
                mime = out.mime();
                store.put(clientRef, r.getId(), formatKey, bytes);
                pinned(r); // a fresh proof is made from the Brand kit as it is now
            } catch (IllegalArgumentException e) {
                throw OrderException.invalid(e.getMessage());
            } catch (Exception e) {
                log.warn("Proof render failed for resource {}: {}", r.getId(), e.getMessage());
                throw new OrderException(502, "The proof could not be made. Please try again.");
            }
        }
        return new ProofFile(mime, bytes);
    }

    /** The asset's preview image (PNG) or its own PDF, or null when it has none. */
    private ProofFile ownFile(String clientRef, ClientResource r, Format format) {
        ClientAsset a = assets.findByIdAndClientRef(r.getAssetId(), clientRef).orElse(null);
        if (a == null) return null;
        try {
            if (format == Format.PNG) {
                if (a.getPreviewKey() == null) return null;
                byte[] png = store.get(clientRef, a.getPreviewKey());
                return png == null || png.length == 0 ? null : new ProofFile("image/png", png);
            }
            if (a.getFormatsJson() == null) return null;
            for (JsonNode f : JSON.readTree(a.getFormatsJson())) {
                if (!"application/pdf".equals(f.path("mime").asText())) continue;
                byte[] pdf = store.get(clientRef, f.path("storageKey").asText());
                if (pdf != null && pdf.length > 0) return new ProofFile("application/pdf", pdf);
            }
        } catch (Exception e) {
            log.warn("Could not read the own file of resource {}: {}", r.getId(), e.getMessage());
        }
        return null;
    }

    public ClientResource approveProof(String clientRef, String id) {
        ClientResource r = live(clientRef, id);
        if (ClientResource.APPROVED.equals(r.getStatus())) return r;
        if (!ClientResource.PROOF_READY.equals(r.getStatus())) {
            throw OrderException.conflict("Look at the proof before approving it.");
        }
        // A design made from the template alone (a kit draft, "Design it") has no asset to print
        // from: the print file is rendered now, without proof marks, from what was approved.
        if (r.getAssetId() == null) renderPrintFile(clientRef, r);
        r.setStatus(ClientResource.APPROVED);
        r.setProofApprovedAt(Instant.now());
        return resources.save(r);
    }

    private void renderPrintFile(String clientRef, ClientResource r) {
        LayoutRenderer rr = renderer.getIfAvailable();
        if (rr == null) throw new OrderException(503, "Rendering is not available right now.");
        PrintTemplate t = templateOf(r);
        boolean raster = false;
        try {
            if (t.getPrintSpecJson() != null) raster = ai.genesisbrands.fulfilment.render.PrintSpec.parse(t.getPrintSpecJson(), JSON).rasterPrintFile();
        } catch (IllegalArgumentException ignored) { /* PDF */ }
        Format f = raster ? Format.PNG : Format.PDF;
        try {
            var out = rr.render(new LayoutRenderer.RenderRequest(t, brand.forClient(clientRef), optionsOf(r), f, false));
            store.put(clientRef, r.getId(), raster ? PRINT_PNG : PRINT_PDF, out.bytes());
        } catch (Exception e) {
            log.warn("Print file render failed for resource {}: {}", r.getId(), e.getMessage());
            throw new OrderException(502, "The print file could not be made. Please try again.");
        }
    }

    // ------------------------------------------------------------ quote and order

    /**
     * Prices the resource (a persisted quote, 30 minute expiry). Quantity defaults to the option,
     * then 1; country to the client's default address, then "US".
     */
    public Quote quote(String clientRef, String id, Integer quantity, String country) {
        ClientResource r = live(clientRef, id);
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
        ClientResource r = live(clientRef, id);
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

    /**
     * The layout content an asset agent wrote for the product's artwork ({@code content.json}), so
     * its proof shows that design; empty for a product laid out from the brand alone.
     */
    public Map<String, Object> contentOf(String clientRef, ClientResource r) {
        if (r.getAssetId() == null) return Map.of();
        try {
            ClientAsset a = assets.findByIdAndClientRef(r.getAssetId(), clientRef).orElse(null);
            if (a == null || a.getFormatsJson() == null) return Map.of();
            for (JsonNode f : JSON.readTree(a.getFormatsJson())) {
                if (!"content".equals(f.path("key").asText())) continue;
                byte[] bytes = store.get(clientRef, f.path("storageKey").asText());
                if (bytes == null || bytes.length == 0) return Map.of();
                return JSON.readValue(bytes, new TypeReference<LinkedHashMap<String, Object>>() {});
            }
        } catch (Exception e) {
            log.warn("Could not read the design content of resource {}: {}", r.getId(), e.getMessage());
        }
        return Map.of();
    }

    private void dropProofs(String clientRef, String id) {
        for (String f : List.of(PROOF_PNG, PROOF_PDF, PRINT_PDF, PRINT_PNG)) {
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
