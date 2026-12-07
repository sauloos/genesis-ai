package ai.genesisbrands.fulfilment.kits;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.StarterKit;
import ai.genesisbrands.fulfilment.StarterKitItem;
import ai.genesisbrands.fulfilment.StarterKitItemRepository;
import ai.genesisbrands.fulfilment.StarterKitRepository;
import ai.genesisbrands.fulfilment.StarterKitSelector;
import ai.genesisbrands.fulfilment.StarterKitService;
import ai.genesisbrands.platform.OutputMode;
import ai.genesisbrands.service.AgentCatalogService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Applies starter kits. {@link #apply} is idempotent per client and kit through
 * {@link StarterKitApplication} rows (unique per client, kit and item):
 * <ul>
 *   <li>Items are filtered by the tenant's {@link StarterKitSelector} (fallback: all).</li>
 *   <li>DRAFT item: a DRAFT {@link ClientResource} whose options carry the perk (an INCLUDED product in My products),
 *       {@code {"kitItemId": "...", "freeQty": n}}. The mockup is rendered by the library from the
 *       template (stream E); nothing is rendered here.</li>
 *   <li>DIGITAL item: a PENDING application row, then {@link KitAssetGenerator} when a bean
 *       exists. Failures mark the row FAILED and never abort the kit; the next apply retries.</li>
 * </ul>
 * A DIGITAL item whose agent is a SLOT agent is marked DONE without generation (the engagement
 * already delivered it). Inactive templates are skipped. Returns the ids of the resources and assets created or completed.
 */
@Service
public class StarterKitServiceImpl implements StarterKitService {

    private static final Logger log = LoggerFactory.getLogger(StarterKitServiceImpl.class);
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};

    private final StarterKitRepository kits;
    private final StarterKitItemRepository items;
    private final StarterKitApplicationRepository applications;
    private final PrintTemplateRepository templates;
    private final ClientResourceRepository resources;
    private final ObjectProvider<StarterKitSelector> selector;
    private final ObjectProvider<KitAssetGenerator> generator;
    private final ObjectProvider<AgentCatalogService> catalog;
    private final ObjectMapper json = new ObjectMapper();

    /** Tags new rows with the client's active workspace; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWorkspaceScope(ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope) {
        this.workspaceScope = workspaceScope;
    }

    /** Pins each included product's usage links to the Brand kit; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.products.ProductService products;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setProducts(ai.genesisbrands.fulfilment.products.ProductService products) {
        this.products = products;
    }

    /** Picks a colour a merch design reads on; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.library.DesignTones tones;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTones(@org.springframework.context.annotation.Lazy ai.genesisbrands.fulfilment.library.DesignTones tones) {
        this.tones = tones;
    }

    /** The client's own files (the brand book a kit book prints); absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.library.LibraryService library;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setLibrary(@org.springframework.context.annotation.Lazy ai.genesisbrands.fulfilment.library.LibraryService library) {
        this.library = library;
    }

    /** Archives the asset a remake replaces; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.ClientAssetRepository assets;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setAssets(ai.genesisbrands.fulfilment.ClientAssetRepository assets) {
        this.assets = assets;
    }

    private String activeWorkspace(String clientRef) {
        return workspaceScope == null ? null : workspaceScope.activeId(clientRef);
    }

    public StarterKitServiceImpl(StarterKitRepository kits, StarterKitItemRepository items,
                                 StarterKitApplicationRepository applications, PrintTemplateRepository templates,
                                 ClientResourceRepository resources, ObjectProvider<StarterKitSelector> selector,
                                 ObjectProvider<KitAssetGenerator> generator,
                                 ObjectProvider<AgentCatalogService> catalog) {
        this.kits = kits;
        this.items = items;
        this.applications = applications;
        this.templates = templates;
        this.resources = resources;
        this.selector = selector;
        this.generator = generator;
        this.catalog = catalog;
    }

    @Override
    public List<StarterKit> kitsFor(String packageCode) {
        if (packageCode == null || packageCode.isBlank()) return List.of();
        return kits.findByActiveTrue().stream().filter(k -> strings(k.getPackageCodesJson()).contains(packageCode)).toList();
    }

    @Override
    public List<String> applyForPackage(String clientRef, String packageCode) {
        List<String> created = new ArrayList<>();
        for (StarterKit kit : kitsFor(packageCode)) {
            try {
                created.addAll(apply(clientRef, kit.getId()));
            } catch (RuntimeException e) {
                log.warn("Starter kit {} failed for a client: {}", kit.getId(), e.getMessage());
            }
        }
        return created;
    }

    @Override
    public List<String> apply(String clientRef, String kitId) {
        List<String> created = new ArrayList<>();
        Optional<StarterKit> kit = kits.findById(kitId).filter(StarterKit::isActive);
        if (kit.isEmpty() || clientRef == null || clientRef.isBlank()) return created;
        List<StarterKitItem> all = items.findByKitIdOrderBySortOrderAsc(kitId);
        List<StarterKitItem> chosen = selector.getIfAvailable(() -> StarterKitSelector.ALL).select(clientRef, kit.get(), all);
        Map<String, StarterKitApplication> done = new java.util.HashMap<>();
        applications.findByClientRefAndKitId(clientRef, kitId).forEach(a -> done.put(a.getItemId(), a));

        for (StarterKitItem item : chosen) {
            if (!all.contains(item)) continue; // a selector may only narrow
            PrintTemplate template = templates.findById(item.getTemplateId()).filter(PrintTemplate::isActive).orElse(null);
            if (template == null) continue;
            StarterKitApplication app = done.get(item.getId());
            if (app == null) {
                app = new StarterKitApplication();
                app.setClientRef(clientRef);
                app.setKitId(kitId);
                app.setItemId(item.getId());
                app.setKind(item.getKind());
                try {
                    if (StarterKitItem.DRAFT.equals(item.getKind())) {
                        ClientResource r = new ClientResource();
                        r.setClientRef(clientRef);
                        r.setTemplateId(template.getId());
                        r.setWorkspaceId(activeWorkspace(clientRef));
                        r.setAssetId(kitArtwork(clientRef, template));
                        Map<String, Object> opts = new java.util.LinkedHashMap<>();
                        opts.put("kitItemId", item.getId());
                        opts.put("freeQty", item.getFreeQty());
                        String colour = readableColour(clientRef, template, r.getAssetId());
                        if (colour != null) opts.put("colour", colour);
                        r.setOptionsJson(json.writeValueAsString(opts));
                        r = resources.save(r);
                        if (products != null) products.pinUsages(r);
                        app.setResourceId(r.getId());
                        app.setStatus(StarterKitApplication.DONE);
                        applications.saveAndFlush(app);
                        created.add(r.getId());
                        continue;
                    }
                    applications.saveAndFlush(app);
                } catch (DataIntegrityViolationException e) {
                    continue; // a concurrent apply won this item
                } catch (Exception e) {
                    log.warn("Could not apply kit item {}: {}", item.getId(), e.getMessage());
                    continue;
                }
            }
            if (!StarterKitItem.DRAFT.equals(item.getKind()) && !StarterKitApplication.DONE.equals(app.getStatus())) {
                generate(app, template, item).ifPresent(created::add);
            }
        }
        return created;
    }

    @Override
    public Optional<String> remakeItem(String clientRef, String kitId, String itemId) {
        if (clientRef == null || clientRef.isBlank()) return Optional.empty();
        StarterKitApplication app = applications.findByClientRefAndKitId(clientRef, kitId).stream()
            .filter(a -> itemId.equals(a.getItemId())).findFirst().orElse(null);
        StarterKitItem item = items.findById(itemId).orElse(null);
        if (app == null || item == null || StarterKitItem.DRAFT.equals(item.getKind())) return Optional.empty();
        PrintTemplate template = templates.findById(item.getTemplateId()).filter(PrintTemplate::isActive).orElse(null);
        if (template == null) return Optional.empty();
        String previous = app.getAssetId();
        Optional<String> made = generate(app, template, item);
        if (made.isPresent() && previous != null && !previous.equals(made.get()) && assets != null) {
            assets.findById(previous).ifPresent(a -> {
                a.setStage(ai.genesisbrands.fulfilment.ClientAsset.STAGE_ARCHIVED);
                assets.save(a);
            });
        }
        return made;
    }

    /**
     * The pre-designed artwork of a DRAFT kit product, through the same design pipeline as the
     * Shop. Null (laid out from the brand) when there is no generator, the template is not
     * designable or the design fails: a kit product is never lost to a failed design.
     */
    private String kitArtwork(String clientRef, PrintTemplate template) {
        // A template that prints a client file as it is (a book) is never designed: it takes the
        // print copy of that file (the brand book) when the kit has it ready, else the client
        // attaches it later from the brand kit ("Use it on…").
        if (ai.genesisbrands.fulfilment.templates.AcceptedKinds.printsAsIs(template)) {
            if (library == null) return null;
            try {
                return library.printFileOfKind(clientRef, ai.genesisbrands.fulfilment.templates.AcceptedKinds.of(template))
                    .orElse(null);
            } catch (RuntimeException e) {
                log.info("Kit book {} waits for its file: {}", template.getId(), e.getMessage());
                return null;
            }
        }
        KitAssetGenerator g = generator.getIfAvailable();
        if (g == null) return null;
        try {
            return g.designDraft(clientRef, template);
        } catch (Exception e) {
            log.warn("Kit design failed for template {}; the product is laid out from the brand: {}",
                template.getId(), e.getMessage());
            return null;
        }
    }

    /** A white logo goes on a dark garment: the colour the kit design reads on, or null for the default. */
    private String readableColour(String clientRef, PrintTemplate template, String assetId) {
        if (tones == null || assetId == null) return null;
        try {
            return tones.readableColour(clientRef, template, assetId);
        } catch (RuntimeException e) {
            log.info("Kit colour for template {} kept the default: {}", template.getId(), e.getMessage());
            return null;
        }
    }

    /** Runs the generator for one DIGITAL application, when a generator bean exists. */
    private Optional<String> generate(StarterKitApplication app, PrintTemplate template, StarterKitItem item) {
        String agentId = item.getAgentId() != null && !item.getAgentId().isBlank() ? item.getAgentId() : template.getProducedBy();
        if (isSlotAgent(agentId)) {
            // A SLOT agent (logo, copy, ...) already produced its one canonical output when the
            // engagement ran, so there is nothing to generate: the item is delivered by the engagement.
            app.setStatus(StarterKitApplication.DONE);
            app.setError(null);
            app.setUpdatedAt(Instant.now());
            applications.save(app);
            return Optional.empty();
        }
        KitAssetGenerator g = generator.getIfAvailable();
        if (g == null) return Optional.empty();
        try {
            if (agentId == null || agentId.isBlank()) throw new IllegalStateException("No agent produces this template");
            String assetId = g.generate(app.getClientRef(), template, agentId);
            app.setAssetId(assetId);
            app.setStatus(StarterKitApplication.DONE);
            app.setError(null);
            app.setUpdatedAt(Instant.now());
            applications.save(app);
            return Optional.ofNullable(assetId);
        } catch (Exception e) {
            app.setStatus(StarterKitApplication.FAILED);
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            app.setError(msg.length() > 500 ? msg.substring(0, 500) : msg);
            app.setUpdatedAt(Instant.now());
            applications.save(app);
            log.warn("Kit asset generation failed for template {}: {}", template.getId(), msg);
            return Optional.empty();
        }
    }

    private boolean isSlotAgent(String agentId) {
        AgentCatalogService c = catalog.getIfAvailable();
        if (c == null || agentId == null) return false;
        return c.listCatalog().stream().anyMatch(a -> agentId.equals(a.agentId()) && a.outputMode() == OutputMode.SLOT);
    }

    private List<String> strings(String text) {
        if (text == null || text.isBlank()) return List.of();
        try {
            return json.readValue(text, STRINGS);
        } catch (Exception e) {
            return List.of();
        }
    }
}
