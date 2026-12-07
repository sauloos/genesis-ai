package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintOrderLine;
import ai.genesisbrands.fulfilment.PrintOrderLineRepository;
import ai.genesisbrands.fulfilment.PrintOrderRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.service.ClientWorkItem;
import ai.genesisbrands.fulfilment.WorkspaceScope;
import ai.genesisbrands.service.ClientWorkspaceProvider;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static ai.genesisbrands.fulfilment.library.LibraryEntry.*;

/**
 * Builds the client's brand kit: the tenant's own deliverables ({@link ClientWorkspaceProvider},
 * optional), stored {@link ClientAsset}s and {@link ClientResource}s merged into one list of
 * {@link LibraryEntry}. Everything is read by the caller's {@code clientRef}; prices come from an
 * optional {@link PricingService} and are simply absent without one.
 */
@Service
public class LibraryService {

    private static final Logger log = LoggerFactory.getLogger(LibraryService.class);
    static final String BASE = "/api/client/library";

    /**
     * The library and what the default view hid.
     *
     * @param identity the colours, type and voice of the one variant on show (the chosen one, or
     *                 the only one), shown as their own brand kit items; null when several variants
     *                 show side by side or the tenant has none
     */
    public record Library(List<LibraryEntry> entries, int hiddenCount, boolean showAll, boolean inProgress,
                          String statusNote, List<Pending> pending, List<Alternate> alternates,
                          ClientWorkItem.Identity identity) {
        public Library {
            pending = pending == null ? List.of() : pending;
            alternates = alternates == null ? List.of() : alternates;
        }
        public Library(List<LibraryEntry> entries, int hiddenCount, boolean showAll, boolean inProgress,
                       String statusNote, List<Pending> pending, List<Alternate> alternates) {
            this(entries, hiddenCount, showAll, inProgress, statusNote, pending, alternates, null);
        }
        public Library(List<LibraryEntry> entries, int hiddenCount, boolean showAll, boolean inProgress,
                       String statusNote, List<Pending> pending) {
            this(entries, hiddenCount, showAll, inProgress, statusNote, pending, List.of());
        }
        public Library(List<LibraryEntry> entries, int hiddenCount, boolean showAll, boolean inProgress,
                       String statusNote) {
            this(entries, hiddenCount, showAll, inProgress, statusNote, List.of(), List.of());
        }
    }

    /**
     * Another variant of the current work item once the client has chosen one: the brand kit
     * shows it on a shelf ("Other directions in your package") so it is never lost, without
     * mixing its files into the chosen kit. A locked one carries its {@code offer}.
     *
     * @param colour     a {@code #rrggbb} chip from the variant's palette, or null
     * @param assetCount how many files it has
     * @param entries    its files as brand kit entries (the shelf shows them and pages through
     *                   them in the viewer); empty for a locked one
     */
    public record Alternate(String workItemId, String key, String label, String descriptor, String previewUrl,
                            String colour, int assetCount, boolean locked, ClientWorkItem.Offer offer,
                            String chosenKey, String chosenLabel, String logoUrl, String logoSvg,
                            List<LibraryEntry> entries, Integer switchesLeft) {
        public Alternate {
            entries = entries == null ? List.of() : entries;
        }
    }

    /**
     * A work item that has nothing to download: still being made, or failed. {@code past} marks
     * one that newer delivered work has replaced (only listed when the client asks for everything).
     */
    public record Pending(String id, String title, boolean failed, boolean past, String stage,
                          ClientWorkItem.Estimate estimate, ClientWorkItem.Failure failure, String statusNote,
                          java.time.Instant updatedAt) {}

    private final ClientAssetRepository assets;
    private final ClientResourceRepository resources;
    private final PrintTemplateRepository templates;
    private final PrintOrderRepository orders;
    private final PrintOrderLineRepository orderLines;
    private final ObjectProvider<ClientWorkspaceProvider> workspace;
    private final ObjectProvider<PricingService> pricing;
    private final ObjectMapper json;
    private final String priceCountry;

    public LibraryService(ClientAssetRepository assets, ClientResourceRepository resources,
                          PrintTemplateRepository templates, PrintOrderRepository orders,
                          PrintOrderLineRepository orderLines, ObjectProvider<ClientWorkspaceProvider> workspace,
                          ObjectProvider<PricingService> pricing, ObjectMapper json,
                          @Value("${genesis.fulfilment.library.price-country:US}") String priceCountry) {
        this.assets = assets;
        this.resources = resources;
        this.templates = templates;
        this.orders = orders;
        this.orderLines = orderLines;
        this.workspace = workspace;
        this.pricing = pricing;
        this.json = json;
        this.priceCountry = priceCountry;
    }

    /** Which assets a starter kit delivered as files; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.kits.StarterKitApplicationRepository kitApplications;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setKitApplications(ai.genesisbrands.fulfilment.kits.StarterKitApplicationRepository kitApplications) {
        this.kitApplications = kitApplications;
    }

    /** The assets a kit delivered as digital files (a letterhead, an email signature). */
    private java.util.Set<String> kitFiles(String clientRef) {
        if (kitApplications == null) return java.util.Set.of();
        try {
            java.util.Set<String> out = new java.util.HashSet<>();
            kitApplications.findByClientRefAndKindAndAssetIdIsNotNull(clientRef, ai.genesisbrands.fulfilment.StarterKitItem.DIGITAL)
                .forEach(a -> out.add(a.getAssetId()));
            return out;
        } catch (RuntimeException e) {
            log.warn("Could not read the kit files for the library: {}", e.toString());
            return java.util.Set.of();
        }
    }

    /**
     * An asset sits with print and merch only when it was made for a printed product. A file a
     * kit delivers (a letterhead made on the printable letterhead template) is a design: no
     * product points at it, so under print it would show nowhere.
     */
    static boolean printGroup(PrintTemplate t, boolean kitFile) {
        return t != null && !t.isDigitalOnly() && !kitFile;
    }

    public Library library(String clientRef, boolean showAll) {
        List<LibraryEntry> out = new ArrayList<>();
        int hidden = 0;
        boolean inProgress = false;
        String note = null;
        List<Pending> pending = List.of();
        List<Alternate> alternates = List.of();
        ClientWorkItem.Identity identity = null;

        ClientWorkspaceProvider provider = workspace.getIfAvailable();
        if (provider != null) {
            List<ClientWorkItem> items = provider.listMine(clientRef);
            for (ClientWorkItem w : items) {
                if (w.inProgress()) inProgress = true;
                if (w.statusNote() != null && w.variants().isEmpty() && note == null) note = w.statusNote();
            }
            Visible v = visibleVariants(items, showAll);
            hidden += v.hidden;
            for (VariantRef ref : v.variants) out.addAll(deliverableEntries(ref, offeredPrintKinds()));
            alternates = v.alternates.stream().map(LibraryService::alternate).toList();
            identity = identityOf(v);
            PendingResult pr = pendingItems(items, showAll);
            pending = pr.items;
            hidden += pr.hidden;
        }

        Map<String, PrintTemplate> tpl = new HashMap<>();
        templates.findAll().forEach(t -> tpl.put(t.getId(), t));
        Map<String, Price> prices = new HashMap<>();

        // With several workspaces (brands), only the open one's assets and resources show.
        List<ClientWorkspaceProvider.Space> spaces = new WorkspaceScope(workspace).spaces(clientRef);
        String activeSpace = spaces.size() > 1 ? WorkspaceScope.activeId(spaces) : null;

        java.util.Set<String> kitFiles = kitFiles(clientRef);
        List<ClientResource> allResources = resources.findByClientRefOrderByCreatedAtDesc(clientRef);
        java.util.Set<String> dropped = droppedArtwork(allResources);
        Map<String, ClientAsset> allAssets = new LinkedHashMap<>();
        for (ClientAsset a : assets.findByClientRefOrderByCreatedAtDesc(clientRef)) {
            allAssets.put(a.getId(), a);
            if (PRINT_COPY.equals(a.getProducedBy())) continue;
            if (activeSpace != null && !activeSpace.equals(spaceOf(a.getWorkspaceId(), a.getCreatedAt(), spaces))) continue;
            if (ClientAsset.STAGE_ARCHIVED.equals(a.getStage()) && !showAll) { hidden++; continue; }
            if (dropped.contains(a.getId()) && !kitFiles.contains(a.getId()) && !showAll) { hidden++; continue; }
            PrintTemplate t = a.getTemplateId() == null ? null : tpl.get(a.getTemplateId());
            boolean print = printGroup(t, kitFiles.contains(a.getId()));
            boolean draft = ClientAsset.STAGE_DRAFT.equals(a.getStage());
            out.add(new LibraryEntry(a.getId(), "asset", a.getLabel() == null ? a.getKind() : a.getLabel(), a.getKind(),
                draft ? STAGE_DRAFT : STAGE_DESIGN, print ? GROUP_PRINT : GROUP_DESIGN,
                a.getPreviewKey() == null ? null : BASE + "/assets/" + a.getId() + "/preview", null,
                assetFormats(a), a.getDerivedFrom(), List.of(),
                print && !draft ? price(a.getTemplateId(), prices, clientRef) : null,
                a.getTemplateId(), !draft, false, null, null, List.of(), false,
                a.getPreviewKey() == null ? null : BASE + "/assets/" + a.getId() + "/preview", a.getUpdatedAt(),
                formatMeta(assetFormats(a)), null));
        }

        Map<String, String> orderStage = orderStages(clientRef);
        for (ClientResource r : allResources) {
            PrintTemplate t = tpl.get(r.getTemplateId());
            ClientAsset base = r.getAssetId() == null ? null : allAssets.get(r.getAssetId());
            if (activeSpace != null) {
                String tag = r.getWorkspaceId() != null ? r.getWorkspaceId() : base == null ? null : base.getWorkspaceId();
                if (!activeSpace.equals(spaceOf(tag, base != null ? base.getCreatedAt() : r.getCreatedAt(), spaces))) continue;
            }
            if (r.getRetiredAt() != null && !showAll) { hidden++; continue; }
            String stage = resourceStage(r, orderStage.get(r.getId()));
            String label = base != null && base.getLabel() != null
                ? base.getLabel() + (t == null ? "" : " · " + t.getName())
                : t == null ? "Design" : t.getName();
            boolean open = STAGE_DRAFT.equals(stage) || STAGE_READY.equals(stage);
            out.add(new LibraryEntry(r.getId(), "resource", label,
                t == null ? "resource" : orDefault(t.getAssetKind(), t.getCategory()),
                stage, GROUP_PRINT,
                base == null || base.getPreviewKey() == null ? null : BASE + "/assets/" + base.getId() + "/preview", null,
                List.of(), r.getAssetId(), List.of(),
                open ? price(r.getTemplateId(), prices, clientRef) : null,
                r.getTemplateId(), STAGE_READY.equals(stage), false, null, null, List.of(), false,
                base == null || base.getPreviewKey() == null ? null : BASE + "/assets/" + base.getId() + "/preview",
                r.getUpdatedAt(), Map.of(), null));
        }

        return new Library(link(out), hidden, showAll, inProgress, note, pending, alternates, identity);
    }

    /**
     * Artwork made for products that no live product prints any more: the artwork of retired
     * products and the earlier versions of a draft (which the draft itself still offers). It stays
     * stored and shows with "show all"; artwork that was never tied to a product is never dropped.
     */
    static java.util.Set<String> droppedArtwork(List<ClientResource> all) {
        java.util.Set<String> tied = new java.util.HashSet<>();
        java.util.Set<String> live = new java.util.HashSet<>();
        for (ClientResource r : all) {
            if (r.getAssetId() != null) {
                tied.add(r.getAssetId());
                if (r.getRetiredAt() == null) live.add(r.getAssetId());
            }
            tied.addAll(ai.genesisbrands.fulfilment.products.ProductService.roundIds(r.getRoundsJson()));
        }
        tied.removeAll(live);
        return tied;
    }

    /** The identity of the one variant on show; none while several show side by side. */
    static ClientWorkItem.Identity identityOf(Visible v) {
        if (v.variants.size() != 1) return null;
        ClientWorkItem.Identity id = v.variants.get(0).variant.identity();
        return id == null || id.isEmpty() ? null : id;
    }

    // ── Merge rules, kept free of storage so they are unit-testable ──

    record VariantRef(ClientWorkItem item, ClientWorkItem.Variant variant, boolean oneShown) {}

    /** A row's workspace: its tag when it still names one, else inferred from when it was made. */
    static String spaceOf(String tag, Instant createdAt, List<ClientWorkspaceProvider.Space> spaces) {
        if (tag != null && spaces.stream().anyMatch(sp -> sp.id().equals(tag))) return tag;
        return WorkspaceScope.inferFor(createdAt, spaces);
    }

    record Visible(List<VariantRef> variants, int hidden, List<VariantRef> alternates) {
        Visible(List<VariantRef> variants, int hidden) { this(variants, hidden, List.of()); }
    }

    /**
     * The founder rule: past engagements and non-chosen directions are hidden by default. The
     * current item is the newest one that has variants; when the client chose a direction only
     * that one shows, otherwise every direction does. The current item's other directions are
     * then {@code alternates} (a shelf, not hidden). {@code showAll} reveals the current item's
     * other directions inline. Earlier runs never show (founder decision 2026-11-30): a client
     * sees only the newest run of a brand; older deliverables stay reachable through Versions.
     */
    static Visible visibleVariants(List<ClientWorkItem> items, boolean showAll) {
        List<VariantRef> shown = new ArrayList<>();
        List<VariantRef> alternates = new ArrayList<>();
        int hidden = 0;
        boolean currentSeen = false;
        for (ClientWorkItem w : items) {
            if (w.variants().isEmpty()) continue;
            if (currentSeen) break;
            boolean current = true;
            currentSeen = true;
            boolean anyChosen = w.variants().stream().anyMatch(ClientWorkItem.Variant::chosen);
            for (ClientWorkItem.Variant v : w.variants()) {
                boolean show = showAll || (current && (!anyChosen || v.chosen()));
                if (show) shown.add(new VariantRef(w, v, !showAll && anyChosen));
                else if (current) alternates.add(new VariantRef(w, v, false));
                else hidden += Math.max(1, v.assets().size());
            }
        }
        return new Visible(shown, hidden, alternates);
    }

    static Alternate alternate(VariantRef ref) {
        ClientWorkItem.Variant v = ref.variant;
        ClientWorkItem.Variant chosen = ref.item.variants().stream().filter(ClientWorkItem.Variant::chosen)
            .findFirst().orElse(null);
        ClientWorkItem.Decision d = v.decision();
        String colour = d == null || d.palette() == null ? null
            : d.palette().stream().filter(c -> c != null && c.matches("#[0-9a-fA-F]{6}")).findFirst().orElse(null);
        String preview = d != null && d.previewUrl() != null ? d.previewUrl()
            : v.assets().stream().map(a -> a.thumbnailUrl() != null ? a.thumbnailUrl() : a.previewUrl())
                .filter(u -> u != null).findFirst().orElse(null);
        // The direction's logo, when the client owns it (a locked direction carries no assets).
        ClientWorkItem.Asset logo = v.locked() ? null : v.assets().stream()
            .filter(a -> "image".equals(a.kind()) && (a.previewUrl() != null || a.inlineSvg() != null))
            .findFirst().orElse(null);
        return new Alternate(ref.item.id(), v.key(), variantName(v), d == null ? null : d.descriptor(), preview, colour,
            v.locked() ? 0 : v.assets().size(), v.locked(), v.locked() ? v.offer() : null,
            chosen == null ? null : chosen.key(), chosen == null ? null : variantName(chosen),
            logo == null ? null : (logo.thumbnailUrl() != null ? logo.thumbnailUrl() : logo.previewUrl()),
            logo == null ? null : logo.inlineSvg(),
            v.locked() ? List.of() : deliverableEntries(new VariantRef(ref.item, v, true)), ref.item.switchesLeft());
    }

    /** The direction's own client-facing name (its Decision label) when it has one, else its key. */
    static String variantName(ClientWorkItem.Variant v) {
        return v.decision() != null && v.decision().label() != null && !v.decision().label().isBlank()
            ? v.decision().label().trim()
            : v.key().isEmpty() ? v.key() : v.key().charAt(0) + v.key().substring(1).toLowerCase();
    }

    record PendingResult(List<Pending> items, int hidden) {}

    /**
     * Items with nothing to download (in progress or failed). One that is newer than the newest
     * delivered work shows; once newer delivered work exists it is past, so it is hidden (and
     * counted) unless {@code showAll}. {@code items} arrive newest first.
     */
    static PendingResult pendingItems(List<ClientWorkItem> items, boolean showAll) {
        int delivered = -1;
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).variants().isEmpty()) { delivered = i; break; }
        }
        List<Pending> out = new ArrayList<>();
        int hidden = 0;
        for (int i = 0; i < items.size(); i++) {
            ClientWorkItem w = items.get(i);
            if (!w.variants().isEmpty()) continue;
            boolean failed = w.failure() != null;
            if (!failed && !w.inProgress() && w.statusNote() == null) continue;
            boolean past = delivered >= 0 && i > delivered;
            if (past) continue;
            out.add(new Pending(w.id(), w.title(), failed, past, w.stage(), w.estimate(), w.failure(),
                w.statusNote(), w.updatedAt()));
        }
        return new PendingResult(out, hidden);
    }

    static List<LibraryEntry> deliverableEntries(VariantRef ref) {
        return deliverableEntries(ref, k -> true);
    }

    /** As above, keeping a deliverable's print kind only where {@code printKind} allows it. */
    static List<LibraryEntry> deliverableEntries(VariantRef ref, java.util.function.Predicate<String> printKind) {
        ClientWorkItem w = ref.item;
        ClientWorkItem.Variant v = ref.variant;
        String dir = variantName(v);
        List<Integer> versions = v.versions() == null ? List.of()
            : v.versions().stream().map(ClientWorkItem.VersionRef::versionNumber).sorted((a, b) -> b - a).toList();
        List<LibraryEntry> out = new ArrayList<>();
        if (v.locked()) {
            out.add(new LibraryEntry(w.id() + ":" + v.key(), "deliverable", dir + " direction", "locked", STAGE_DESIGN,
                GROUP_DESIGN, v.decision() == null ? null : v.decision().previewUrl(), null, List.of(), null, List.of(),
                null, null, false, true, w.id(), v.key(), versions, v.chosen(),
                v.decision() == null ? null : v.decision().previewUrl(), w.updatedAt(), Map.of(), v.offer()));
            return out;
        }
        int i = 0;
        for (ClientWorkItem.Asset a : v.assets()) {
            String id = a.id() != null ? a.id() : w.id() + ":" + v.key() + ":" + i;
            List<Format> formats = new ArrayList<>();
            a.formats().forEach(f -> formats.add(new Format(f.key(), f.mime(), f.url())));
            if (formats.isEmpty() && a.downloadUrl() != null) {
                formats.add(new Format("image".equals(a.kind()) ? "zip" : "pdf",
                    "image".equals(a.kind()) ? "application/zip" : "application/pdf", a.downloadUrl()));
            }
            // "Anchored Brand Book" already names its direction; only a bare label gets the prefix.
            boolean named = dir != null && a.label() != null
                && a.label().toLowerCase(java.util.Locale.ROOT).startsWith(dir.toLowerCase(java.util.Locale.ROOT));
            String label = ref.oneShown || named ? a.label() : dir + " · " + a.label();
            boolean ready = w.unlocked() && a.ready() && !formats.isEmpty();
            out.add(new LibraryEntry(id, "deliverable", label, a.kind(), STAGE_DESIGN, GROUP_DESIGN, a.previewUrl(),
                a.inlineSvg(), w.unlocked() ? formats : List.of(), a.derivedFrom(), List.of(), null, null, ready,
                !w.unlocked(), w.id(), v.key(), versions, v.chosen(),
                a.thumbnailUrl() != null ? a.thumbnailUrl() : a.previewUrl(), a.updatedAt(), a.meta(), null,
                List.of(), List.of(), List.of(), printKind.test(a.printKind()) ? blankToNull(a.printKind()) : null));
            i++;
        }
        return out;
    }

    /** {"format": "PDF, PNG"} from the stored formats; empty when there are none. */
    static Map<String, String> formatMeta(List<Format> formats) {
        if (formats == null || formats.isEmpty()) return Map.of();
        String names = formats.stream().filter(f -> !isSideFile(f.key()))
            .map(f -> f.key().replaceAll("^print-", "").toUpperCase())
            .distinct().collect(java.util.stream.Collectors.joining(", "));
        return Map.of("format", names);
    }

    /** A per-side file of a two-sided or folded asset (its preview, print image or index), not a download. */
    static boolean isSideFile(String key) {
        return key != null && (key.startsWith("face-") || key.equals("faces") || key.matches("print-png-.+"));
    }

    static String resourceStage(ClientResource r, String orderLineStatus) {
        return switch (r.getStatus() == null ? "" : r.getStatus()) {
            case ClientResource.APPROVED -> STAGE_READY;
            case ClientResource.ORDERED -> switch (orderLineStatus == null ? "" : orderLineStatus) {
                case PrintOrder.IN_PRODUCTION -> STAGE_PRODUCTION;
                case PrintOrder.SHIPPED -> STAGE_SHIPPED;
                case PrintOrder.DELIVERED -> STAGE_DELIVERED;
                default -> STAGE_ORDERED;
            };
            default -> STAGE_DRAFT;
        };
    }

    /** Fills each entry's "made from this" children from the others' {@code derivedFrom}. */
    static List<LibraryEntry> link(List<LibraryEntry> entries) {
        Map<String, List<String>> kids = new HashMap<>();
        for (LibraryEntry e : entries) {
            if (e.derivedFrom() != null) kids.computeIfAbsent(e.derivedFrom(), k -> new ArrayList<>()).add(e.id());
        }
        return entries.stream().map(e -> kids.containsKey(e.id()) ? e.withChildren(kids.get(e.id())) : e).toList();
    }

    // ── Storage-backed helpers ──

    /** The latest non-cancelled line status per resource id, across the client's orders. */
    private Map<String, String> orderStages(String clientRef) {
        Map<String, String> out = new HashMap<>();
        try {
            // Newest order first: the first status seen for a resource is its latest.
            for (PrintOrder o : orders.findByClientRefOrderByCreatedAtDesc(clientRef)) {
                for (PrintOrderLine l : orderLines.findByOrderId(o.getId())) {
                    if (PrintOrder.CANCELLED.equals(l.getStatus())) continue;
                    out.putIfAbsent(l.getResourceId(), l.getStatus());
                }
            }
        } catch (RuntimeException e) {
            log.warn("Could not read order status for the library: {}", e.toString());
        }
        return out;
    }

    private List<Format> assetFormats(ClientAsset a) {
        List<Format> out = new ArrayList<>();
        if (a.getFormatsJson() == null || a.getFormatsJson().isBlank()) return out;
        try {
            List<ClientAssetStore.StoredFormat> list = json.readValue(a.getFormatsJson(),
                new TypeReference<List<ClientAssetStore.StoredFormat>>() {});
            for (ClientAssetStore.StoredFormat f : list) {
                out.add(new Format(f.key(), f.mime(), BASE + "/assets/" + a.getId() + "/files/" + f.key(),
                    ai.genesisbrands.fulfilment.render.OfficeFiles.labelOf(a.getKind(), f.key())));
            }
            // A kind that names its downloads lists them in its own order (Word template first).
            List<String> order = ai.genesisbrands.fulfilment.render.OfficeFiles.downloadOrder(a.getKind());
            if (!order.isEmpty()) {
                out.sort(java.util.Comparator.comparingInt(f -> {
                    int i = order.indexOf(f.key());
                    return i < 0 ? order.size() : i;
                }));
            }
        } catch (Exception e) {
            log.warn("Unreadable formats on asset {}: {}", a.getId(), e.toString());
        }
        return out;
    }

    /** Lowest known unit price for a template at quantity 1, or null when there is no pricing. */
    Price price(String templateId, Map<String, Price> cache, String clientRef) {
        if (templateId == null) return null;
        PricingService svc = pricing.getIfAvailable();
        if (svc == null) return null;
        if (cache.containsKey(templateId)) return cache.get(templateId);
        String gk = clientRef + "|" + templateId;
        TimedPrice hit = galleryPrices.get(gk);
        if (hit != null && hit.at() > System.currentTimeMillis() - GALLERY_PRICE_TTL_MS) {
            cache.put(templateId, hit.price());
            return hit.price();
        }
        Price p = null;
        try {
            ClientResource probe = new ClientResource();
            probe.setClientRef(clientRef);
            probe.setTemplateId(templateId);
            PricingService.Quote q = svc.quote(probe, 1, priceCountry);
            if (q != null && q.lines() != null && !q.lines().isEmpty() && q.lines().get(0).unitPrice() != null) {
                p = new Price(q.lines().get(0).unitPrice(), q.currency());
            }
        } catch (RuntimeException e) {
            // Digital-only, unmapped or unpriced templates just show no price.
        }
        cache.put(templateId, p);
        if (galleryPrices.size() > 20000) galleryPrices.clear();
        galleryPrices.put(gk, new TimedPrice(p, System.currentTimeMillis()));
        return p;
    }

    /** Catalogue prices per client (tier discounts differ), kept briefly so every catalogue page is quick. */
    static final long GALLERY_PRICE_TTL_MS = 10 * 60 * 1000L;
    private final java.util.concurrent.ConcurrentHashMap<String, TimedPrice> galleryPrices = new java.util.concurrent.ConcurrentHashMap<>();

    private record TimedPrice(Price price, long at) {}

    /**
     * Marks an asset that is only a print copy of a deliverable ({@link #printFileFor}). The brand
     * kit never lists it, since the deliverable itself is already there; the product made from it
     * shows instead.
     */
    public static final String PRINT_COPY = "print-copy";

    private DeliverableFiles deliverableFiles;
    private ClientAssetStore store;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDeliverableFiles(DeliverableFiles deliverableFiles) {
        this.deliverableFiles = deliverableFiles;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setStore(ClientAssetStore store) {
        this.store = store;
    }

    /** Why a deliverable could not be made into a print file, with the status to answer with. */
    public static class PrintFileException extends RuntimeException {
        private final int status;

        public PrintFileException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    /**
     * The id of a {@link ClientAsset} holding the finished file of one of the client's own printable
     * deliverables (an entry with a {@code printKind}), so it can go on a product that prints it as
     * it is. The asset has that print kind and is made once per version of the deliverable: its id
     * is derived from the entry and its {@code updatedAt}, so asking again reuses it and a newer
     * version makes a new one. The entry is looked up in the caller's own library, and the bytes
     * come from the tenant's {@link DeliverableFiles}, which checks ownership again.
     *
     * @throws PrintFileException 404 when the entry is not the client's printable deliverable,
     *                            409 when it is not ready, 503 when the tenant gives no files
     */
    /**
     * A deliverable's print kind, only while an active template prints that kind as it is. A
     * finished file (the brand book) goes on no other product, so with no such template the entry
     * offers no "Use it on…" and no print copy can be made.
     */
    private java.util.function.Predicate<String> offeredPrintKinds() {
        java.util.Set<String> listed = new java.util.HashSet<>();
        templates.findByActiveTrueOrderByCategoryAscNameAsc()
            .forEach(t -> listed.addAll(ai.genesisbrands.fulfilment.templates.AcceptedKinds.of(t)));
        return k -> k != null && !k.isBlank() && listed.contains(k.trim().toLowerCase(java.util.Locale.ROOT));
    }

    /**
     * The print copy of the client's own finished file of one of {@code kinds} (their brand book),
     * for a product that prints it as it is: the chosen direction's file first. Empty when the
     * client has no such file in their kit yet.
     */
    public Optional<String> printFileOfKind(String clientRef, java.util.Collection<String> kinds) {
        java.util.Set<String> wanted = new java.util.HashSet<>();
        kinds.forEach(k -> { if (k != null) wanted.add(k.trim().toLowerCase(java.util.Locale.ROOT)); });
        return library(clientRef, true).entries().stream()
            .filter(x -> "deliverable".equals(x.source()) && x.printKind() != null && x.ready()
                && wanted.contains(x.printKind().toLowerCase(java.util.Locale.ROOT)))
            .sorted(java.util.Comparator.comparing((LibraryEntry x) -> !x.chosen()))
            .findFirst()
            .map(x -> printFileFor(clientRef, x.id()));
    }

    public String printFileFor(String clientRef, String entryId) {
        LibraryEntry e = entryId == null ? null : library(clientRef, true).entries().stream()
            .filter(x -> entryId.equals(x.id()) && "deliverable".equals(x.source()) && x.printKind() != null)
            .findFirst().orElse(null);
        if (e == null) throw new PrintFileException(404, "We could not find that file in your brand kit.");
        if (!e.ready()) throw new PrintFileException(409, "That file is not ready to print yet.");
        if (deliverableFiles == null || store == null) throw new PrintFileException(503, "Printing this file is not available.");

        String id = java.util.UUID.nameUUIDFromBytes((clientRef + "|" + entryId + "|" + e.updatedAt())
            .getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        if (assets.findByIdAndClientRef(id, clientRef).isPresent()) return id;

        byte[] pdf = deliverableFiles.pdf(clientRef, e.workItemId(), e.direction(), e.printKind())
            .filter(b -> b.length > 0)
            .orElseThrow(() -> new PrintFileException(404, "We could not find the file for that item."));
        List<ClientAssetStore.StoredFormat> formats = new ArrayList<>();
        String previewKey = null;
        try {
            formats.add(new ClientAssetStore.StoredFormat("pdf", "application/pdf", store.put(clientRef, id, "pdf", pdf)));
            byte[] png = firstPagePng(pdf);
            if (png != null) {
                previewKey = store.put(clientRef, id, "png", png);
                formats.add(new ClientAssetStore.StoredFormat("png", "image/png", previewKey));
            }
        } catch (java.io.IOException ex) {
            throw new PrintFileException(503, "We could not store the file. Please try again.");
        }

        ClientAsset a = new ClientAsset();
        a.setId(id);
        a.setClientRef(clientRef);
        a.setKind(e.printKind());
        a.setLabel(e.label());
        try {
            a.setFormatsJson(json.writeValueAsString(formats));
        } catch (Exception ex) {
            throw new PrintFileException(503, "We could not store the file. Please try again.");
        }
        a.setPreviewKey(previewKey);
        a.setProducedBy(PRINT_COPY);
        a.setStage(ClientAsset.STAGE_READY);
        a.setWorkspaceId(new WorkspaceScope(workspace).activeId(clientRef));
        assets.save(a);
        return id;
    }

    /** Page 1 of a PDF as a PNG preview, or null when it cannot be drawn. */
    static byte[] firstPagePng(byte[] pdf) {
        try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.pdmodel.PDDocument.load(pdf)) {
            if (doc.getNumberOfPages() == 0) return null;
            java.awt.image.BufferedImage img = new org.apache.pdfbox.rendering.PDFRenderer(doc)
                .renderImageWithDPI(0, 72, org.apache.pdfbox.rendering.ImageType.RGB);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            javax.imageio.ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (Exception | LinkageError ex) {
            log.warn("Could not draw a preview of a print file: {}", ex.getMessage());
            return null;
        }
    }

    public Optional<ClientAsset> ownedAsset(String clientRef, String assetId) {
        return assets.findByIdAndClientRef(assetId, clientRef);
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static String orDefault(String v, String d) {
        return v == null || v.isBlank() ? d : v;
    }
}
