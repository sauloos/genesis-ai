package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductUsage;
import ai.genesisbrands.fulfilment.ProductUsageRepository;
import ai.genesisbrands.fulfilment.WorkspaceScope;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.templates.AcceptedKinds;
import ai.genesisbrands.fulfilment.photos.ProductPhotoService;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.render.TwoUpScene;
import ai.genesisbrands.service.ClientBrandProvider;
import ai.genesisbrands.service.ClientWorkspaceProvider;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * My products: a product is a {@link ClientResource} (template + artwork + options + status),
 * seen through the client's words. This service adds what the order workflow does not need:
 * the client-facing status ({@link ProductStatus}), the printed sides of its artwork, the usage
 * links to Brand kit items pinned to the version the artwork was made from, retiring, and the
 * one-off migration of template-made library assets into products.
 */
@Service("clientProductService")
public class ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductService.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String LIBRARY = "/api/client/library";

    private final ClientResourceRepository resources;
    private final ClientAssetRepository assets;
    private final PrintTemplateRepository templates;
    private final ProductUsageRepository usages;
    private final ObjectProvider<ClientBrandProvider> brands;
    private final WorkspaceScope workspaces;

    public ProductService(ClientResourceRepository resources, ClientAssetRepository assets,
                          PrintTemplateRepository templates, ProductUsageRepository usages,
                          ObjectProvider<ClientBrandProvider> brands,
                          ObjectProvider<ClientWorkspaceProvider> workspaces) {
        this.resources = resources;
        this.assets = assets;
        this.templates = templates;
        this.usages = usages;
        this.brands = brands;
        this.workspaces = new WorkspaceScope(workspaces);
    }

    private ProductPhotoService photos;

    /** Optional: without it products show their flat artwork only. */
    @Autowired(required = false)
    public void setPhotos(ProductPhotoService photos) {
        this.photos = photos;
    }

    private ai.genesisbrands.fulfilment.library.DesignTones tones;

    /** The logo tone per colour; lazy, since it reads products through the resource service too. */
    @Autowired(required = false)
    public void setTones(@org.springframework.context.annotation.Lazy ai.genesisbrands.fulfilment.library.DesignTones tones) {
        this.tones = tones;
    }

    private ai.genesisbrands.fulfilment.library.LibraryService library;

    /** The client's files, for a kit book that waits for its brand book; lazy, the library reads products too. */
    @Autowired(required = false)
    public void setLibrary(@org.springframework.context.annotation.Lazy ai.genesisbrands.fulfilment.library.LibraryService library) {
        this.library = library;
    }

    /**
     * A book printed from a client file (a kit's brand book) that was granted before the file was
     * ready takes the file as soon as it is: its print copy becomes the product's artwork. Returns
     * the artwork it now has, or null while the file is still not ready.
     */
    private ClientAsset waitingBookFile(ClientResource r, PrintTemplate t) {
        if (library == null || t == null || r.getAssetId() != null || r.getRetiredAt() != null
            || !AcceptedKinds.printsAsIs(t)) return null;
        try {
            String id = library.printFileOfKind(r.getClientRef(), AcceptedKinds.of(t)).orElse(null);
            if (id == null) return null;
            r.setAssetId(id);
            resources.save(r);
            log.info("Kit book {} took the client's file {}", r.getId(), id);
            return artwork(r);
        } catch (RuntimeException e) {
            log.info("Kit book {} still waits for its file: {}", r.getId(), e.getMessage());
            return null;
        }
    }

    /** One Brand kit item a product uses; {@code current} is false when the item has changed since. */
    public record Usage(String item, String version, boolean current) {}

    /** One downloadable file of the artwork ({@code /api/client/library/assets/{artwork}/files/{key}}). */
    public record ArtworkFile(String key, String mime) {}

    public record Product(String id, String name, String templateId, String templateName, String category,
                          String status, String workflowStatus, String artworkAssetId, List<String> sides, List<ArtworkFile> files,
                          String previewUrl, List<String> photos, Map<String, Object> options, int freeQty, List<Usage> usages,
                          boolean outdated, Instant retiredAt, Instant createdAt, Instant updatedAt, List<Round> rounds,
                          int changesUsed, int changesIncluded, String reviewNote, String madeFrom,
                          List<String> leftOut, boolean changeNotCounted) {

        public Product {
            rounds = rounds == null ? List.of() : List.copyOf(rounds);
            leftOut = leftOut == null ? List.of() : List.copyOf(leftOut);
        }

        /**
         * {@code leftOut}: what the last change asked for that was left out because the client has
         * not given it; {@code changeNotCounted}: the designer could make none of that change, so
         * it did not use an included change or a design.
         */
        public Product(String id, String name, String templateId, String templateName, String category,
                       String status, String workflowStatus, String artworkAssetId, List<String> sides, List<ArtworkFile> files,
                       String previewUrl, List<String> photos, Map<String, Object> options, int freeQty, List<Usage> usages,
                       boolean outdated, Instant retiredAt, Instant createdAt, Instant updatedAt, List<Round> rounds,
                       int changesUsed, int changesIncluded, String reviewNote, String madeFrom) {
            this(id, name, templateId, templateName, category, status, workflowStatus, artworkAssetId, sides, files, previewUrl,
                photos, options, freeQty, usages, outdated, retiredAt, createdAt, updatedAt, rounds, changesUsed, changesIncluded,
                reviewNote, madeFrom, List.of(), false);
        }

        /** {@code madeFrom} names the client's file a book prints page for page ("brand book"); null otherwise. */
        public Product(String id, String name, String templateId, String templateName, String category,
                       String status, String workflowStatus, String artworkAssetId, List<String> sides, List<ArtworkFile> files,
                       String previewUrl, List<String> photos, Map<String, Object> options, int freeQty, List<Usage> usages,
                       boolean outdated, Instant retiredAt, Instant createdAt, Instant updatedAt, List<Round> rounds,
                       int changesUsed, int changesIncluded, String reviewNote) {
            this(id, name, templateId, templateName, category, status, workflowStatus, artworkAssetId, sides, files, previewUrl,
                photos, options, freeQty, usages, outdated, retiredAt, createdAt, updatedAt, rounds, changesUsed, changesIncluded,
                reviewNote, null);
        }

        public Product(String id, String name, String templateId, String templateName, String category,
                       String status, String workflowStatus, String artworkAssetId, List<String> sides, List<ArtworkFile> files,
                       String previewUrl, List<String> photos, Map<String, Object> options, int freeQty, List<Usage> usages,
                       boolean outdated, Instant retiredAt, Instant createdAt, Instant updatedAt, List<Round> rounds,
                       int changesUsed, int changesIncluded) {
            this(id, name, templateId, templateName, category, status, workflowStatus, artworkAssetId, sides, files, previewUrl,
                photos, options, freeQty, usages, outdated, retiredAt, createdAt, updatedAt, rounds, changesUsed, changesIncluded, null);
        }

        public Product(String id, String name, String templateId, String templateName, String category,
                       String status, String workflowStatus, String artworkAssetId, List<String> sides, List<ArtworkFile> files,
                       String previewUrl, List<String> photos, Map<String, Object> options, int freeQty, List<Usage> usages,
                       boolean outdated, Instant retiredAt, Instant createdAt, Instant updatedAt, List<Round> rounds) {
            this(id, name, templateId, templateName, category, status, workflowStatus, artworkAssetId, sides, files, previewUrl,
                photos, options, freeQty, usages, outdated, retiredAt, createdAt, updatedAt, rounds, 0, ProductDrafts.CHANGES_INCLUDED);
        }

        public Product(String id, String name, String templateId, String templateName, String category,
                       String status, String workflowStatus, String artworkAssetId, List<String> sides, List<ArtworkFile> files,
                       String previewUrl, List<String> photos, Map<String, Object> options, int freeQty, List<Usage> usages,
                       boolean outdated, Instant retiredAt, Instant createdAt, Instant updatedAt) {
            this(id, name, templateId, templateName, category, status, workflowStatus, artworkAssetId, sides, files, previewUrl,
                photos, options, freeQty, usages, outdated, retiredAt, createdAt, updatedAt, List.of());
        }
    }

    /** An earlier design round of a draft: {@code version} counts from 1; the current artwork is the next number. */
    public record Round(String assetId, int version, String previewUrl) {}

    /** What the migration would do, or did: the assets turned into products. */
    public record Migration(boolean dryRun, int clients, List<String> assetIds) {}

    // ------------------------------------------------------------ read

    /** The client's products in the open workspace, newest first; retired ones only with {@code includeRetired}. */
    public List<Product> list(String clientRef, boolean includeRetired) {
        List<ClientWorkspaceProvider.Space> spaces = workspaces.spaces(clientRef);
        String active = spaces.size() > 1 ? WorkspaceScope.activeId(spaces) : null;
        Map<String, String> current = currentVersions(clientRef);
        Map<String, List<ProductUsage>> byResource = new HashMap<>();
        for (ProductUsage u : usages.findByClientRef(clientRef)) {
            byResource.computeIfAbsent(u.getResourceId(), k -> new ArrayList<>()).add(u);
        }
        Map<String, PrintTemplate> tpl = new HashMap<>();
        List<Product> out = new ArrayList<>();
        for (ClientResource r : resources.findByClientRefOrderByCreatedAtDesc(clientRef)) {
            if (r.getRetiredAt() != null && !includeRetired) continue;
            ClientAsset art = artwork(r);
            if (active != null) {
                String tag = r.getWorkspaceId() != null ? r.getWorkspaceId() : art == null ? null : art.getWorkspaceId();
                if (!active.equals(spaceOf(tag, art != null ? art.getCreatedAt() : r.getCreatedAt(), spaces))) continue;
            }
            PrintTemplate t = tpl.computeIfAbsent(r.getTemplateId(), id -> templates.findById(id).orElse(null));
            if (art == null) art = waitingBookFile(r, t);
            out.add(view(r, t, art, byResource.getOrDefault(r.getId(), List.of()), current, photoUrls(t, art, r), rounds(r)));
        }
        return out;
    }

    public Product get(String clientRef, String id) {
        ClientResource r = own(clientRef, id);
        PrintTemplate t = templates.findById(r.getTemplateId()).orElse(null);
        ClientAsset art = artwork(r);
        if (art == null) art = waitingBookFile(r, t);
        return view(r, t, art, usages.findByResourceId(r.getId()), currentVersions(clientRef), photoUrls(t, art, r), rounds(r));
    }

    /** The ids of the client's live (not retired) products that use a Brand kit item. */
    public List<String> usedIn(String clientRef, String item) {
        Set<String> live = liveIds(clientRef);
        return usages.findByClientRefAndKitItem(clientRef, item).stream()
            .map(ProductUsage::getResourceId).filter(live::contains).distinct().toList();
    }

    /** "Used in N products" for every item at once. */
    public Map<String, Integer> usageCounts(String clientRef) {
        Set<String> live = liveIds(clientRef);
        Map<String, Set<String>> by = new LinkedHashMap<>();
        for (ProductUsage u : usages.findByClientRef(clientRef)) {
            if (live.contains(u.getResourceId())) by.computeIfAbsent(u.getKitItem(), k -> new HashSet<>()).add(u.getResourceId());
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        by.forEach((k, v) -> out.put(k, v.size()));
        return out;
    }

    // ------------------------------------------------------------ write

    /**
     * Pins the product's usage links to the Brand kit as it is now. Called when its artwork is
     * made: on creation, and again whenever a fresh proof is rendered. Never fails the caller, so
     * it runs outside a transaction of its own: each save commits (or fails) where it is caught.
     */
    public void pinUsages(ClientResource r) {
        if (r == null || r.getId() == null) return;
        try {
            Map<String, String> now = currentVersions(r.getClientRef());
            if (now.isEmpty()) return;
            Map<String, ProductUsage> have = new HashMap<>();
            usages.findByResourceId(r.getId()).forEach(u -> have.put(u.getKitItem(), u));
            for (Map.Entry<String, String> e : now.entrySet()) {
                ProductUsage u = have.get(e.getKey());
                if (u == null) {
                    u = new ProductUsage();
                    u.setClientRef(r.getClientRef());
                    u.setResourceId(r.getId());
                    u.setKitItem(e.getKey());
                } else if (e.getValue().equals(u.getItemVersion())) {
                    continue;
                }
                u.setItemVersion(e.getValue());
                usages.save(u);
            }
        } catch (RuntimeException e) {
            log.warn("Could not record what product {} uses: {}", r.getId(), e.getMessage());
        }
    }

    /** Takes a product off the shelf. Nothing is deleted; an ordered product keeps its artwork. */
    public Product retire(String clientRef, String id) {
        ClientResource r = own(clientRef, id);
        if (r.getRetiredAt() == null) {
            r.setRetiredAt(Instant.now());
            r = resources.save(r);
        }
        return get(clientRef, r.getId());
    }

    /** Longest name a client may give a product. */
    public static final int NAME_MAX = 80;

    /** Renames the product; a blank name goes back to the default. */
    public Product rename(String clientRef, String id, String name) {
        ClientResource r = own(clientRef, id);
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (n.length() > NAME_MAX) throw OrderException.invalid("A name can be up to " + NAME_MAX + " characters.");
        r.setName(n.isEmpty() ? null : n);
        r = resources.save(r);
        return get(clientRef, r.getId());
    }

    /**
     * What a product is called before the client names it: a book printed from a file takes its
     * template's product name ("Premium brand book"), anything else its artwork's label, then the
     * template's name.
     */
    static String defaultName(PrintTemplate t, ClientAsset art) {
        String asIs = AcceptedKinds.productName(t);
        if (asIs != null) return asIs;
        if (art != null && art.getLabel() != null && !art.getLabel().isBlank()) return art.getLabel();
        return t != null && t.getName() != null ? t.getName() : "Product";
    }

    public Product restore(String clientRef, String id) {
        ClientResource r = own(clientRef, id);
        if (r.getRetiredAt() != null) {
            r.setRetiredAt(null);
            r = resources.save(r);
        }
        return get(clientRef, r.getId());
    }

    /**
     * Turns library assets made for a printable template, and not yet any product's artwork, into
     * DRAFT products with that asset as artwork. Idempotent: a second run finds nothing to do.
     * {@code dryRun} only reports.
     */
    @Transactional
    public Migration migrateTemplateAssets(boolean dryRun) {
        Set<String> used = new HashSet<>();
        resources.findByAssetIdIsNotNull().forEach(r -> used.add(r.getAssetId()));
        Map<String, PrintTemplate> tpl = new HashMap<>();
        List<String> ids = new ArrayList<>();
        Set<String> clients = new HashSet<>();
        for (ClientAsset a : assets.findByTemplateIdIsNotNull()) {
            if (used.contains(a.getId()) || !ClientAsset.STAGE_READY.equals(a.getStage())) continue;
            PrintTemplate t = tpl.computeIfAbsent(a.getTemplateId(), id -> templates.findById(id).orElse(null));
            if (t == null || t.isDigitalOnly()) continue;
            ids.add(a.getId());
            clients.add(a.getClientRef());
            if (dryRun) continue;
            ClientResource r = new ClientResource();
            r.setClientRef(a.getClientRef());
            r.setAssetId(a.getId());
            r.setTemplateId(t.getId());
            r.setOptionsJson("{}");
            r.setStatus(ClientResource.DRAFT);
            r.setWorkspaceId(a.getWorkspaceId());
            r.setCreatedAt(a.getCreatedAt());
            pinUsages(resources.save(r));
        }
        return new Migration(dryRun, clients.size(), ids);
    }

    // ------------------------------------------------------------ helpers

    private ClientResource own(String clientRef, String id) {
        return resources.findByIdAndClientRef(id == null ? "" : id, clientRef)
            .orElseThrow(() -> OrderException.notFound("Product not found."));
    }

    private Set<String> liveIds(String clientRef) {
        Set<String> live = new HashSet<>();
        for (ClientResource r : resources.findByClientRefOrderByCreatedAtDesc(clientRef)) {
            if (r.getRetiredAt() == null) live.add(r.getId());
        }
        return live;
    }

    private ClientAsset artwork(ClientResource r) {
        return r.getAssetId() == null ? null : assets.findByIdAndClientRef(r.getAssetId(), r.getClientRef()).orElse(null);
    }

    Map<String, String> currentVersions(String clientRef) {
        ClientBrandProvider p = brands.getIfAvailable();
        if (p == null || clientRef == null) return Map.of();
        try {
            return p.brandFor(clientRef).map(BrandKitVersions::of).orElse(Map.of());
        } catch (RuntimeException e) {
            log.warn("Could not read the brand for product usages: {}", e.getMessage());
            return Map.of();
        }
    }

    /** The artwork on its product's photos (the compositor's mockups) in the product's colour, first photo first. */
    private List<String> photoUrls(PrintTemplate t, ClientAsset art, ClientResource r) {
        if (t != null && art == null && photos != null) {
            // Nothing placed yet (a kit book waiting for its file): the product's own catalogue
            // photos, never a bare proof of an empty layout.
            try {
                return photos.forTemplate(t, r.getClientRef(), photoOption(r)).stream()
                    .map(p -> "/api/client/templates/" + t.getId() + "/photos/" + p.getId() + "?v=" + p.version()).toList();
            } catch (RuntimeException e) {
                log.warn("Could not list photos for template {}: {}", t.getId(), e.getMessage());
                return List.of();
            }
        }
        if (t == null || art == null || art.getPreviewKey() == null) return List.of();
        List<String> out = new ArrayList<>();
        // A flat two-sided design (a business card) shows both sides together first.
        if (twoSided(t, art)) {
            long v = art.getUpdatedAt() == null ? 0 : art.getUpdatedAt().toEpochMilli();
            out.add(LIBRARY + "/assets/" + art.getId() + "/two-up?v=" + v);
        }
        if (photos == null) return out;
        Object colour = options(r.getOptionsJson()).get("colour");
        Object decoration = options(r.getOptionsJson()).get(ai.genesisbrands.fulfilment.render.Decorations.OPTION);
        String tint = (colour instanceof String c && !c.isBlank()
            ? "&colour=" + java.net.URLEncoder.encode(c, java.nio.charset.StandardCharsets.UTF_8) : "")
            // a decoration other than the default shows its own look (printed, not stitched)
            + (decoration instanceof String d && !ai.genesisbrands.fulfilment.render.Decorations.isDefault(t.getPrintSpecJson(), d)
                ? "&decoration=" + java.net.URLEncoder.encode(d, java.nio.charset.StandardCharsets.UTF_8) : "")
            + toneParam(r, art, colour instanceof String c ? c : null);
        try {
            photos.forTemplate(t, r.getClientRef(), photoOption(r)).stream()
                .map(p -> LIBRARY + "/assets/" + art.getId() + "/mockups/" + t.getId() + "/" + p.getId() + "?v=" + p.version() + tint)
                .forEach(out::add);
        } catch (RuntimeException e) {
            log.warn("Could not list photos for template {}: {}", t.getId(), e.getMessage());
        }
        return out;
    }

    /** The photo the client picked to show the product on, first in its photos. */
    private static String photoOption(ClientResource r) {
        return r.getShowPhotoId();
    }

    /**
     * Shows the product on the photo the client picked in "Show it on…" (one of the photo choices
     * for its template and this client); null or blank goes back to the usual order. Only the
     * pictures change: never the design, the print file, the options or the price.
     */
    public List<ProductPhotoService.PhotoChoice> photoChoices(String clientRef, String id) {
        ClientResource r = own(clientRef, id);
        PrintTemplate t = templates.findById(r.getTemplateId()).orElse(null);
        return t == null || photos == null ? List.of() : photos.choices(t, clientRef);
    }

    public Product showOn(String clientRef, String id, String photoId) {
        ClientResource r = own(clientRef, id);
        String pick = photoId == null || photoId.isBlank() ? null : photoId.strip();
        if (pick != null) {
            PrintTemplate t = templates.findById(r.getTemplateId()).orElse(null);
            boolean offered = t != null && photos != null
                && photos.choices(t, clientRef).stream().anyMatch(c -> c.photoId().equals(pick));
            if (!offered) throw OrderException.invalid("That photo isn't offered for this product.");
        }
        r.setShowPhotoId(pick);
        r = resources.save(r);
        return get(clientRef, r.getId());
    }

    /** {@code &tone=} when the logo takes a tone other than the design's own on the product's colour. */
    private String toneParam(ClientResource r, ClientAsset art, String colour) {
        if (tones == null) return "";
        try {
            String tone = tones.toneFor(r.getClientRef(), r, colour);
            return tone == null || tone.equals(tones.ink(r.getClientRef(), art).mainTone()) ? "" : "&tone=" + tone;
        } catch (RuntimeException e) {
            log.warn("Could not read the logo tone of product {}: {}", r.getId(), e.getMessage());
            return "";
        }
    }

    private static boolean twoSided(PrintTemplate t, ClientAsset art) {
        if (t.getPrintSpecJson() == null || art.getFormatsJson() == null || !art.getFormatsJson().contains("\"face-")) {
            return false;
        }
        try {
            List<ClientAssetStore.StoredFormat> formats = JSON.readValue(art.getFormatsJson(),
                new TypeReference<List<ClientAssetStore.StoredFormat>>() {});
            return TwoUpScene.fits(PrintSpec.parse(t.getPrintSpecJson(), JSON), formats);
        } catch (Exception e) {
            return false;
        }
    }

    static Product view(ClientResource r, PrintTemplate t, ClientAsset art, List<ProductUsage> links, Map<String, String> current,
                        List<String> photoUrls) {
        return view(r, t, art, links, current, photoUrls, List.of());
    }

    static Product view(ClientResource r, PrintTemplate t, ClientAsset art, List<ProductUsage> links, Map<String, String> current,
                        List<String> photoUrls, List<Round> rounds) {
        Map<String, Object> options = options(r.getOptionsJson());
        List<Usage> used = new ArrayList<>();
        boolean outdated = false;
        for (ProductUsage u : links) {
            String now = current.get(u.getKitItem());
            boolean same = now == null || now.equals(u.getItemVersion());
            if (!same) outdated = true;
            used.add(new Usage(u.getKitItem(), u.getItemVersion(), same));
        }
        String templateName = t == null ? null : t.getName();
        String name = defaultName(t, art);
        if (r.getName() != null && !r.getName().isBlank()) name = r.getName();
        String preview = art != null && art.getPreviewKey() != null ? LIBRARY + "/assets/" + art.getId() + "/preview"
            // laid out from the Brand kit (no artwork of its own): its rendered layout
            : art == null && t != null && !t.isDigitalOnly() && r.getId() != null
                ? "/api/client/products/" + r.getId() + "/preview?v="
                    + (r.getUpdatedAt() == null ? 0 : r.getUpdatedAt().toEpochMilli())
                : null;
        String status = ProductStatus.of(r, options);
        return new Product(r.getId(), name, r.getTemplateId(), templateName, t == null ? null : t.getCategory(),
            status, r.getStatus(), r.getAssetId(), sides(art), files(art), preview, photoUrls, options, ProductStatus.freeQty(options),
            used, outdated && !ProductStatus.ORDERED.equals(status) && !ProductStatus.RETIRED.equals(status),
            r.getRetiredAt(), r.getCreatedAt(), r.getUpdatedAt(), rounds,
            r.getChangesUsed() == null ? 0 : r.getChangesUsed(), ProductDrafts.CHANGES_INCLUDED,
            art == null ? null : art.getReviewNote(),
            t != null && ai.genesisbrands.fulfilment.templates.AcceptedKinds.printsAsIs(t) ? ProductDrafts.madeFrom(t) : null,
            leftOut(art), art != null && "none".equals(art.getChangeMade()));
    }

    /** The details the artwork's change left out for want of the client's information. */
    static List<String> leftOut(ClientAsset art) {
        if (art == null || art.getLeftOutJson() == null || art.getLeftOutJson().isBlank()) return List.of();
        try {
            return JSON.readValue(art.getLeftOutJson(), new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    /** The draft's earlier rounds that still exist, oldest first. */
    List<Round> rounds(ClientResource r) {
        List<String> ids = roundIds(r.getRoundsJson());
        List<Round> out = new ArrayList<>();
        int n = 0;
        for (String id : ids) {
            n++;
            ClientAsset a = assets.findByIdAndClientRef(id, r.getClientRef()).orElse(null);
            if (a == null) continue;
            out.add(new Round(id, n, a.getPreviewKey() == null ? null : LIBRARY + "/assets/" + id + "/preview"));
        }
        return out;
    }

    /** The asset ids in a {@code roundsJson} value; empty when blank or unreadable. */
    public static List<String> roundIds(String roundsJson) {
        if (roundsJson == null || roundsJson.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        try {
            for (JsonNode n : JSON.readTree(roundsJson)) if (n.isTextual() && !n.asText().isBlank()) out.add(n.asText());
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }

    /** The printed sides of the artwork, from its {@code face-<side>} files; one unnamed side otherwise. */
    static List<String> sides(ClientAsset art) {
        if (art == null || art.getFormatsJson() == null || art.getFormatsJson().isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        try {
            for (JsonNode f : JSON.readTree(art.getFormatsJson())) {
                String key = f.path("key").asText("");
                if (key.startsWith("face-") && key.length() > 5 && !out.contains(key.substring(5))) out.add(key.substring(5));
            }
        } catch (Exception e) {
            return List.of();
        }
        return out.isEmpty() ? List.of("front") : out;
    }

    /** The artwork's stored files (print PDFs, PNGs, faces), for the drawer's downloads. */
    static List<ArtworkFile> files(ClientAsset art) {
        if (art == null || art.getFormatsJson() == null || art.getFormatsJson().isBlank()) return List.of();
        List<ArtworkFile> out = new ArrayList<>();
        try {
            for (JsonNode f : JSON.readTree(art.getFormatsJson())) {
                String key = f.path("key").asText("");
                if (key.isBlank() || key.startsWith("mockup-") || "faces".equals(key)) continue;
                out.add(new ArtworkFile(key, f.path("mime").asText(null)));
            }
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }

    private static Map<String, Object> options(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            return JSON.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    static String spaceOf(String tag, Instant createdAt, List<ClientWorkspaceProvider.Space> spaces) {
        if (tag != null && spaces.stream().anyMatch(sp -> sp.id().equals(tag))) return tag;
        return WorkspaceScope.inferFor(createdAt, spaces);
    }
}
