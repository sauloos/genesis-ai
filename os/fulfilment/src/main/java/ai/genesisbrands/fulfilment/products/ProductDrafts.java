package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.DesignAllowance;
import ai.genesisbrands.fulfilment.LayoutRenderer;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductUsageRepository;
import ai.genesisbrands.fulfilment.generation.ArtDirection;
import ai.genesisbrands.fulfilment.generation.AssetGenerationService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * The creation drawer's backend: choose a product, say what it should look like, then review the
 * draft (accept, ask for changes or discard). A draft is a {@link ClientResource} whose artwork is
 * designed by the template's own asset agent from the client's brand (resolved server-side) and
 * their instructions. Each design and each round of changes uses one design from the monthly
 * allowance; accepting and discarding are free. A template without an available asset agent is
 * laid out from the brand alone, with no instructions.
 */
@Service
public class ProductDrafts {

    private static final Logger log = LoggerFactory.getLogger(ProductDrafts.class);
    static final int MAX_TEXT = 2000;

    private final ResourceService resources;
    private final ClientResourceRepository resourceRows;
    private final ClientAssetRepository assets;
    private final PrintTemplateRepository templates;
    private final ProductUsageRepository usages;
    private final ProductService products;
    private final ObjectProvider<AssetGenerationService> generation;
    private final ObjectProvider<AgentCatalogService> catalog;
    private final ObjectProvider<ai.genesisbrands.fulfilment.photos.ProductPhotoService> photos;
    private final ObjectMapper json = new ObjectMapper();

    public ProductDrafts(ResourceService resources, ClientResourceRepository resourceRows, ClientAssetRepository assets,
                         PrintTemplateRepository templates, ProductUsageRepository usages,
                         ProductService products, ObjectProvider<AssetGenerationService> generation,
                         ObjectProvider<AgentCatalogService> catalog,
                         ObjectProvider<ai.genesisbrands.fulfilment.photos.ProductPhotoService> photos) {
        this.photos = photos;
        this.resources = resources;
        this.resourceRows = resourceRows;
        this.assets = assets;
        this.templates = templates;
        this.usages = usages;
        this.products = products;
        this.generation = generation;
        this.catalog = catalog;
    }

    /** One printed side the design is made for. */
    public record Side(String key, String label, String size) {}

    /**
     * What the drawer shows before the client commits: the product's sides and colours, whether
     * instructions apply ({@code designable}) and the design rounds left (null when unlimited).
     */
    public record Setup(String templateId, String name, String category, String size, List<Side> sides,
                        Object colours, boolean designable, Long designsRemaining, Integer designsPerMonth,
                        List<String> photos) {}

    public Setup setup(String clientRef, String templateId) {
        PrintTemplate t = printable(templateId);
        Object colours = resources.choicesFor(t).get("colours");
        DesignAllowance.Allowance a = resources.allowance(clientRef).orElse(null);
        List<Side> sides = sides(t);
        return new Setup(t.getId(), t.getName(), t.getCategory(), sides.isEmpty() ? null : sides.get(0).size(), sides,
            colours == null ? List.of() : colours, designable(t), a == null ? null : a.remaining(), a == null ? null : a.perMonth(),
            photoUrls(t));
    }

    /** The catalogue photos of the product (the same URLs the catalogue cards use), so the drawer shows every one. */
    private List<String> photoUrls(PrintTemplate t) {
        ai.genesisbrands.fulfilment.photos.ProductPhotoService ps = photos == null ? null : photos.getIfAvailable();
        if (ps == null) return List.of();
        return ps.forTemplate(t).stream()
            .map(p -> "/api/client/templates/" + t.getId() + "/photos/" + p.getId() + "?v=" + p.version()).toList();
    }

    /** Makes a draft: one design round, the agent's design when the template has one, the chosen colour. */
    public ProductService.Product create(String clientRef, String templateId, String colour, String instructions) {
        return create(clientRef, templateId, colour, instructions, ArtDirection.SHOP_DEFAULT);
    }

    /** {@link #create} from a named origin (Shop, Consultant, a logo version, a connector, the kit). */
    public ProductService.Product create(String clientRef, String templateId, String colour, String instructions,
                                         ArtDirection direction) {
        PrintTemplate t = printable(templateId);
        resources.requireDesignRound(clientRef);
        String artwork = designable(t) ? design(clientRef, t, text(instructions), null, null, direction) : null;
        ClientResource r = resources.createFromTemplate(clientRef, t.getId());
        if (artwork != null) r = resources.replaceArtwork(clientRef, r.getId(), artwork);
        if (colour != null && !colour.isBlank()) {
            try {
                resources.setOptions(clientRef, r.getId(), Map.of("colour", colour));
            } catch (OrderException e) {
                log.info("Draft {} kept the default colour: {}", r.getId(), e.getMessage());
            }
        }
        return products.get(clientRef, r.getId());
    }

    static final String REFRESH_FEEDBACK = "The brand changed since this was made. Use the current logo, colours, fonts "
        + "and words, and keep the message and layout otherwise.";

    /**
     * "Your brand changed": a new draft of this product made from the current brand, keeping its
     * content and colour. The old product is untouched (it may be ordered) until the client
     * accepts the new one and retires the old. Uses one design, like any draft.
     */
    public ProductService.Product refresh(String clientRef, String id) {
        ClientResource old = resources.get(clientRef, id);
        if (old.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it first.");
        PrintTemplate t = printable(old.getTemplateId());
        resources.requireDesignRound(clientRef);
        String artwork = designable(t) ? design(clientRef, t, null, REFRESH_FEEDBACK, resources.contentOf(clientRef, old),
            ArtDirection.of(ArtDirection.REFRESH)) : null;
        ClientResource r = resources.createFromTemplate(clientRef, t.getId());
        if (artwork != null) r = resources.replaceArtwork(clientRef, r.getId(), artwork);
        Object colour = products.get(clientRef, old.getId()).options().get("colour");
        if (colour instanceof String c && !c.isBlank()) {
            try {
                resources.setOptions(clientRef, r.getId(), Map.of("colour", c));
            } catch (OrderException e) {
                log.info("Refreshed draft {} kept the default colour: {}", r.getId(), e.getMessage());
            }
        }
        return products.get(clientRef, r.getId());
    }

    /** A round of changes: the agent revises the current design with the client's feedback. */
    public ProductService.Product change(String clientRef, String id, String feedback) {
        return change(clientRef, id, feedback, ArtDirection.SHOP_DEFAULT);
    }

    /** {@link #change} from a named origin (the Consultant follows the client's words closely). */
    public ProductService.Product change(String clientRef, String id, String feedback, ArtDirection direction) {
        String fb = text(feedback);
        if (fb == null) throw OrderException.invalid("Say what to change.");
        ClientResource r = resources.get(clientRef, id);
        if (r.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it to change it.");
        if (ClientResource.ORDERED.equals(r.getStatus())) {
            throw OrderException.conflict("This item has been ordered and can no longer be changed.");
        }
        PrintTemplate t = resources.templateOf(r);
        if (!designable(t)) {
            throw OrderException.conflict("This product is laid out from your brand automatically, so it cannot take instructions.");
        }
        resources.requireDesignRound(clientRef);
        String previousAsset = r.getAssetId();
        String artwork = design(clientRef, t, null, fb, resources.contentOf(clientRef, r), direction);
        resources.useDesignRound(clientRef);
        ClientResource now = resources.replaceArtwork(clientRef, id, artwork);
        keepRound(clientRef, now, previousAsset);
        return products.get(clientRef, id);
    }

    /** At most this many earlier rounds are kept on a draft; older ones are archived. */
    static final int KEPT_ROUNDS = 5;

    /**
     * Goes back to an earlier round of a draft ("v1"): that artwork becomes current and the current
     * one joins the earlier rounds, so the client can switch again. Uses no design round.
     */
    public ProductService.Product useRound(String clientRef, String id, String assetId) {
        ClientResource r = resources.get(clientRef, id);
        if (!ClientResource.DRAFT.equals(r.getStatus()) || r.getRetiredAt() != null) {
            throw OrderException.conflict("Only a draft can go back to an earlier version.");
        }
        List<String> ids = new ArrayList<>(ProductService.roundIds(r.getRoundsJson()));
        if (assetId == null || !ids.remove(assetId)) throw OrderException.notFound("That version is not on this draft.");
        String current = r.getAssetId();
        ClientResource now = resources.replaceArtwork(clientRef, id, assetId);
        if (current != null && !current.equals(assetId)) ids.add(current);
        now.setRoundsJson(writeRounds(ids));
        resourceRows.save(now);
        return products.get(clientRef, id);
    }

    /** Adds the replaced artwork to the draft's earlier rounds, archiving the oldest past {@link #KEPT_ROUNDS}. */
    private void keepRound(String clientRef, ClientResource r, String previousAsset) {
        if (previousAsset == null || previousAsset.equals(r.getAssetId())) return;
        List<String> ids = new ArrayList<>(ProductService.roundIds(r.getRoundsJson()));
        ids.remove(previousAsset);
        ids.add(previousAsset);
        while (ids.size() > KEPT_ROUNDS) archiveRound(clientRef, ids.remove(0), r.getId());
        r.setRoundsJson(writeRounds(ids));
        resourceRows.save(r);
    }

    /** Archives every earlier round of the draft and forgets them (accepted or discarded). */
    private void dropRounds(String clientRef, ClientResource r) {
        List<String> ids = ProductService.roundIds(r.getRoundsJson());
        if (ids.isEmpty()) return;
        ids.forEach(a -> { if (!a.equals(r.getAssetId())) archiveRound(clientRef, a, null); });
        r.setRoundsJson(null);
    }

    private String writeRounds(List<String> ids) {
        if (ids.isEmpty()) return null;
        try {
            return json.writeValueAsString(ids);
        } catch (Exception e) {
            return null;
        }
    }

    /** Accepts the draft: its proof is made, so it is ready to order, and its artwork joins the Brand kit. */
    public ProductService.Product accept(String clientRef, String id) {
        ClientResource r = resources.get(clientRef, id);
        if (r.getRetiredAt() != null) throw OrderException.conflict("This product is retired. Restore it first.");
        if (!ProductService.roundIds(r.getRoundsJson()).isEmpty()) {
            dropRounds(clientRef, r);
            r = resourceRows.save(r);
        }
        if (ClientResource.DRAFT.equals(r.getStatus())) resources.proof(clientRef, id, LayoutRenderer.Format.PNG);
        if (r.getAssetId() != null) {
            assets.findByIdAndClientRef(r.getAssetId(), clientRef)
                .filter(a -> ClientAsset.STAGE_DRAFT.equals(a.getStage()))
                .ifPresent(a -> {
                    a.setStage(ClientAsset.STAGE_READY);
                    assets.save(a);
                });
        }
        return products.get(clientRef, id);
    }

    /**
     * Throws away a draft that was never accepted: the product goes, and its draft artwork is
     * archived (hidden, not deleted). An accepted product is retired instead.
     */
    public void discard(String clientRef, String id) {
        ClientResource r = resources.get(clientRef, id);
        if (!ClientResource.DRAFT.equals(r.getStatus())) {
            throw OrderException.conflict("Only a draft can be discarded. Retire this product instead.");
        }
        String art = r.getAssetId();
        List<String> earlier = ProductService.roundIds(r.getRoundsJson());
        usages.deleteAll(usages.findByResourceId(r.getId()));
        resourceRows.delete(r);
        archiveRound(clientRef, art, null);
        earlier.forEach(a -> archiveRound(clientRef, a, null));
    }

    // ------------------------------------------------------------ helpers

    private String design(String clientRef, PrintTemplate t, String hints, String feedback, Map<String, Object> previous,
                          ArtDirection direction) {
        AssetGenerationService g = generation.getIfAvailable();
        if (g == null) throw new OrderException(503, "Designing is not available right now.");
        AssetGenerationService.AssetResult result;
        try {
            result = g.designForTemplate(t, clientRef, hints, feedback, previous, direction);
        } catch (RuntimeException e) {
            log.warn("Design for template {} failed: {}", t.getId(), e.getMessage());
            throw new OrderException(502, "The design could not be made. Please try again.");
        }
        if (result.assetId() == null) throw new OrderException(502, "The design could not be saved. Please try again.");
        assets.findByIdAndClientRef(result.assetId(), clientRef).ifPresent(a -> {
            a.setStage(ClientAsset.STAGE_DRAFT);
            assets.save(a);
        });
        return result.assetId();
    }

    /**
     * Archives the artwork of an earlier round when nothing else prints it and it was made for
     * this product's template by a design round (never a kit asset the client made elsewhere).
     */
    private void archiveRound(String clientRef, String assetId, String keepFor) {
        if (assetId == null) return;
        ClientAsset a = assets.findByIdAndClientRef(assetId, clientRef).orElse(null);
        if (a == null || a.getTemplateId() == null || a.getProducedBy() == null) return;
        boolean used = resources.list(clientRef).stream()
            .anyMatch(x -> assetId.equals(x.getAssetId()) && !Objects.equals(x.getId(), keepFor));
        if (used) return;
        a.setStage(ClientAsset.STAGE_ARCHIVED);
        assets.save(a);
    }

    /** Instructions are optional; trimmed and capped. */
    static String text(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > MAX_TEXT ? t.substring(0, MAX_TEXT) : t;
    }

    private PrintTemplate printable(String templateId) {
        if (templateId == null || templateId.isBlank()) throw OrderException.invalid("Choose a product to design.");
        PrintTemplate t = templates.findById(templateId).filter(PrintTemplate::isActive)
            .orElseThrow(() -> OrderException.notFound("Template not found."));
        if (t.isDigitalOnly()) throw OrderException.invalid("That template is digital only and cannot be printed.");
        return t;
    }

    /** Instructions apply when the template's agent is installed and offered to clients. */
    boolean designable(PrintTemplate t) {
        AssetGenerationService g = generation.getIfAvailable();
        if (g == null || !g.canDesign(t)) return false;
        AgentCatalogService c = catalog.getIfAvailable();
        return c == null || c.isAvailableForLiveView(t.getProducedBy());
    }

    List<Side> sides(PrintTemplate t) {
        if (t.getPrintSpecJson() == null || t.getPrintSpecJson().isBlank()) return List.of();
        try {
            PrintSpec spec = PrintSpec.parse(t.getPrintSpecJson(), json);
            String unit = spec.unit().name().toLowerCase(Locale.ROOT);
            List<Side> out = new ArrayList<>();
            for (PrintSpec.Face f : spec.faces()) {
                out.add(new Side(f.key(), f.label(), num(spec.trimW()) + " × " + num(spec.trimH()) + " " + unit));
            }
            return out;
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    private static String num(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
    }
}
