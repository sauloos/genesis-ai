package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.fulfilment.DesignAllowance;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductDesignJob;
import ai.genesisbrands.fulfilment.ProductDesignJobRepository;
import ai.genesisbrands.fulfilment.generation.ArtDirection;
import ai.genesisbrands.fulfilment.library.DesignImages;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.products.ProductDrafts;
import ai.genesisbrands.fulfilment.products.ProductService;
import ai.genesisbrands.fulfilment.products.ProductStatus;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Product design for a client's own app or model, over the connectors: list the products the
 * client can design (the Shop catalogue), start a design, poll it, look at the result, ask for a
 * change and approve it. Every design goes through the one product pipeline ({@link ProductDrafts}
 * → {@code AssetGenerationService} → {@code ProductArtDirector}) with the {@link ArtDirection#CONNECTOR}
 * origin, so it is charged exactly like the Shop: a new design uses one design from the monthly
 * allowance, each design includes {@link ProductDrafts#CHANGES_INCLUDED} rounds of changes and a
 * later round uses another design. A design takes minutes, so it runs as a job
 * ({@link ProductDesignJob}) that the caller polls.
 * <p>
 * The client is always the connector key's, resolved server-side; their brand is loaded by the
 * pipeline from that identity and never taken from the caller. A product made by an agent is
 * offered only while that agent passes {@link AgentCatalogService#isAvailableForCustomerTools},
 * the same check the Shop's "designable" and the Consultant use. Approving publishes the draft and
 * approves its proof, which is what lets an order through, so it needs the {@code orders:write}
 * scope like {@code resources_approve_proof}.
 */
@Service
@ConditionalOnClass(name = "ai.genesisbrands.connector.auth.ConnectorKeyRepository")
public class ConnectorProductDesigns {

    private static final Logger log = LoggerFactory.getLogger(ConnectorProductDesigns.class);
    /** Design runs one client may have going at once. */
    static final int MAX_RUNNING = 2;
    /** A run still RUNNING after this long was cut off (a restart); it is shown as failed. */
    static final Duration STALE_AFTER = Duration.ofMinutes(30);
    static final ArtDirection DIRECTION = ArtDirection.of(ArtDirection.CONNECTOR);

    private final ProductDrafts drafts;
    private final ProductService products;
    private final ResourceService resources;
    private final PrintTemplateRepository templates;
    private final FulfilmentClientApi api;
    private final ProductDesignJobRepository jobs;
    private final AgentCatalogService catalog;
    private final ConnectorOrdering ordering;
    private final DesignImages images;
    private final Executor executor;
    private final Clock clock;
    private final ExecutorService ownPool;
    private final ObjectMapper json = new ObjectMapper();
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    @Autowired
    public ConnectorProductDesigns(ProductDrafts drafts, ProductService products, ResourceService resources,
                                   PrintTemplateRepository templates, FulfilmentClientApi api, ProductDesignJobRepository jobs,
                                   AgentCatalogService catalog, ConnectorOrdering ordering, DesignImages images) {
        this(drafts, products, resources, templates, api, jobs, catalog, ordering, images, null, Clock.systemUTC());
    }

    /** {@code executor} null runs designs on this service's own small pool. */
    ConnectorProductDesigns(ProductDrafts drafts, ProductService products, ResourceService resources,
                            PrintTemplateRepository templates, FulfilmentClientApi api, ProductDesignJobRepository jobs,
                            AgentCatalogService catalog, ConnectorOrdering ordering, DesignImages images,
                            Executor executor, Clock clock) {
        this.drafts = drafts;
        this.products = products;
        this.resources = resources;
        this.templates = templates;
        this.api = api;
        this.jobs = jobs;
        this.catalog = catalog;
        this.ordering = ordering;
        this.images = images;
        this.clock = clock;
        if (executor == null) {
            this.ownPool = Executors.newFixedThreadPool(3, r -> {
                Thread t = new Thread(r, "connector-product-design");
                t.setDaemon(true);
                return t;
            });
            this.executor = ownPool;
        } else {
            this.ownPool = null;
            this.executor = executor;
        }
    }

    @PreDestroy
    void stop() {
        if (ownPool != null) ownPool.shutdownNow();
    }

    // ------------------------------------------------------------ shapes

    /** A product the client can design, with the choices the Shop drawer offers. */
    public record DesignableProduct(String templateId, String name, String category, String assetKind,
                                    BigDecimal fromPrice, String currency, boolean takesNote, Object colours, Object stocks,
                                    List<ProductDrafts.Side> sides) {}

    /** The catalogue plus the designs left this month (null when designs are not limited). */
    public record Catalogue(List<DesignableProduct> products, Long designsRemaining, Integer designsPerMonth,
                            int changesIncluded) {}

    public record StartRequest(String templateId, String colour, List<String> colours, String stock, String note) {}

    /** One picture of a product; {@code url} is served to the same connector key. */
    public record Image(int index, String kind, String url) {}

    public record ImageFile(String mime, byte[] bytes) {}

    /**
     * A product as the connector shows it: our names, its status, changes left and its pictures.
     * {@code pages} is how many pages a book printed from the client's own file has (each one at
     * {@code /api/connect/products/{id}/pages/{n}}, from 1); null for any other product.
     */
    public record ProductView(String id, String name, String product, String templateId, String status,
                              Map<String, Object> options, int changesUsed, int changesIncluded,
                              boolean nextChangeUsesDesign, boolean brandChangedSince, boolean designing,
                              List<Image> images, Integer pages, Instant createdAt, Instant updatedAt,
                              List<String> leftOut, boolean changeNotCounted) {}

    public record JobView(String jobId, String op, String status, String productId, String error, Integer errorStatus,
                          Instant createdAt, Instant finishedAt, ProductView product, String next) {}

    // ------------------------------------------------------------ catalogue

    public Catalogue catalogue(String client) {
        List<DesignableProduct> out = new ArrayList<>();
        for (FulfilmentClientApi.TemplateView v : api.templates(client, this::offered)) {
            try {
                ProductDrafts.Setup s = drafts.setup(client, v.id());
                out.add(new DesignableProduct(v.id(), v.name(), v.category(), v.assetKind(), v.fromPrice(), v.currency(),
                    s.designable(), s.colours(), s.stocks(), s.sides()));
            } catch (OrderException e) {
                log.debug("Template {} left out of the connector catalogue: {}", v.id(), e.getMessage());
            }
        }
        DesignAllowance.Allowance a = resources.allowance(client).orElse(null);
        boolean limited = a != null && a.enforced();
        return new Catalogue(out, limited ? a.remaining() : null, limited ? a.perMonth() : null, ProductDrafts.CHANGES_INCLUDED);
    }

    /** A template is offered when it has no agent, or its agent is offered to clients' tools. */
    boolean offered(PrintTemplate t) {
        return blank(t.getProducedBy()) || catalog.isAvailableForCustomerTools(t.getProducedBy());
    }

    // ------------------------------------------------------------ jobs

    /** Starts a new design (one design from the allowance when it is made). 429 when none are left. */
    public JobView start(ConnectorPrincipal p, StartRequest body) {
        String client = p.clientUserId();
        if (body == null || blank(body.templateId())) throw OrderException.invalid("Choose a product to design (templateId).");
        PrintTemplate t = templates.findById(body.templateId()).filter(PrintTemplate::isActive)
            .orElseThrow(() -> OrderException.notFound("Template not found."));
        if (!blank(t.getProducedBy())) catalog.requireAvailableForCustomerTools(t.getProducedBy());
        ProductDrafts.Setup setup = drafts.setup(client, t.getId());   // printable, not digital-only
        Map<String, Object> options = new LinkedHashMap<>();
        if (!blank(body.colour())) options.put("colour", body.colour().trim());
        if (body.colours() != null && !body.colours().isEmpty()) options.put("colours", body.colours());
        if (!blank(body.stock())) options.put("stock", body.stock().trim());
        ProductDesignJob job = new ProductDesignJob();
        job.setClientRef(client);
        job.setConnectorKeyId(p.keyId());
        job.setOp(ProductDesignJob.CREATE);
        job.setTemplateId(t.getId());
        job.setNote(setup.designable() ? clip(body.note()) : null);
        job.setOptionsJson(write(options));
        return launch(client, job, true);
    }

    /** A round of changes: included while the design has some left, otherwise one design. */
    public JobView change(ConnectorPrincipal p, String productId, String feedback) {
        String client = p.clientUserId();
        String fb = clip(feedback);
        if (fb == null) throw OrderException.invalid("Say what to change (feedback).");
        ProductService.Product product = products.get(client, productId);
        if (ProductStatus.ORDERED.equals(product.status())) {
            throw OrderException.conflict("This product has been ordered and can no longer be changed.");
        }
        if (product.retiredAt() != null) throw OrderException.conflict("This product is retired. Restore it to change it.");
        templates.findById(product.templateId()).map(PrintTemplate::getProducedBy).filter(a -> !a.isBlank())
            .ifPresent(catalog::requireAvailableForCustomerTools);
        if (jobs.existsByClientRefAndProductIdAndStatus(client, product.id(), ProductDesignJob.RUNNING)) {
            throw OrderException.conflict("This product is being designed. Wait for that run to finish.");
        }
        ProductDesignJob job = new ProductDesignJob();
        job.setClientRef(client);
        job.setConnectorKeyId(p.keyId());
        job.setOp(ProductDesignJob.CHANGE);
        job.setTemplateId(product.templateId());
        job.setProductId(product.id());
        job.setNote(fb);
        return launch(client, job, product.changesUsed() >= product.changesIncluded());
    }

    /**
     * Saves the job and runs it in the background. Under a per-client lock: at most
     * {@link #MAX_RUNNING} runs at once, and no more runs that would use a design than the
     * client has designs left (so parallel calls cannot overspend the allowance).
     */
    private JobView launch(String client, ProductDesignJob job, boolean usesDesign) {
        ProductDesignJob saved;
        synchronized (locks.computeIfAbsent(client, k -> new Object())) {
            List<ProductDesignJob> running = running(client);
            if (running.size() >= MAX_RUNNING) {
                throw new OrderException(429, "You already have " + running.size()
                    + " designs in progress. Wait for one to finish (products_get_design_job).");
            }
            if (usesDesign) {
                long pending = running.stream().filter(j -> Boolean.TRUE.equals(j.getUsesDesign())).count();
                resources.allowance(client).filter(DesignAllowance.Allowance::enforced).ifPresent(a -> {
                    if (a.remaining() - pending <= 0) {
                        throw new OrderException(429, "You have used this month's " + a.perMonth() + " designs.");
                    }
                });
            }
            job.setStatus(ProductDesignJob.RUNNING);
            job.setUsesDesign(usesDesign);
            saved = jobs.save(job);
        }
        String id = saved.getId();
        try {
            executor.execute(() -> run(id, client));
        } catch (RejectedExecutionException e) {
            fail(saved, 503, "Designing is busy right now. Please try again in a minute.");
        }
        return view(jobs.findByIdAndClientRef(id, client).orElse(saved));
    }

    /** Runs one job through the product pipeline and records how it ended. */
    void run(String jobId, String client) {
        ProductDesignJob job = jobs.findByIdAndClientRef(jobId, client).orElse(null);
        if (job == null || !ProductDesignJob.RUNNING.equals(job.getStatus())) return;
        try {
            ProductService.Product p;
            if (ProductDesignJob.CREATE.equals(job.getOp())) {
                Map<String, Object> o = read(job.getOptionsJson());
                @SuppressWarnings("unchecked")
                List<String> colours = o.get("colours") instanceof List<?> l ? (List<String>) l : null;
                p = drafts.create(client, job.getTemplateId(), str(o.get("colour")), colours, str(o.get("stock")),
                    job.getNote(), DIRECTION);
            } else {
                p = drafts.change(client, job.getProductId(), job.getNote(), DIRECTION);
            }
            if (p != null && p.id() != null) job.setProductId(p.id());
            job.setStatus(ProductDesignJob.READY);
            job.setError(null);
            job.setErrorStatus(null);
            job.setFinishedAt(clock.instant());
            jobs.save(job);
        } catch (OrderException e) {
            fail(job, e.status(), e.getMessage());
        } catch (ResponseStatusException e) {
            fail(job, e.getStatusCode().value(), e.getReason() == null ? "The design could not be made." : e.getReason());
        } catch (RuntimeException e) {
            log.warn("Connector design job {} failed", jobId, e);
            fail(job, 500, "The design could not be made. Please try again.");
        }
    }

    private void fail(ProductDesignJob job, int status, String message) {
        job.setStatus(ProductDesignJob.FAILED);
        job.setError(message == null ? "The design could not be made." : clipTo(message, 1000));
        job.setErrorStatus(status);
        job.setFinishedAt(clock.instant());
        jobs.save(job);
    }

    public JobView job(String client, String jobId) {
        ProductDesignJob j = jobs.findByIdAndClientRef(jobId == null ? "" : jobId, client)
            .orElseThrow(() -> OrderException.notFound("Design job not found."));
        return view(expireIfStale(j));
    }

    public List<JobView> jobs(String client) {
        return jobs.findTop50ByClientRefOrderByCreatedAtDesc(client).stream()
            .map(this::expireIfStale).map(j -> view(j, false)).toList();
    }

    private List<ProductDesignJob> running(String client) {
        return jobs.findTop50ByClientRefOrderByCreatedAtDesc(client).stream()
            .map(this::expireIfStale)
            .filter(j -> ProductDesignJob.RUNNING.equals(j.getStatus())).toList();
    }

    private ProductDesignJob expireIfStale(ProductDesignJob j) {
        if (ProductDesignJob.RUNNING.equals(j.getStatus()) && j.getCreatedAt() != null
            && j.getCreatedAt().plus(STALE_AFTER).isBefore(clock.instant())) {
            fail(j, 500, "The design run was interrupted. Check products_list before starting it again.");
        }
        return j;
    }

    private JobView view(ProductDesignJob j) {
        return view(j, true);
    }

    private JobView view(ProductDesignJob j, boolean withProduct) {
        boolean running = ProductDesignJob.RUNNING.equals(j.getStatus());
        ProductView product = null;
        if (withProduct && !running && j.getProductId() != null) {
            try {
                product = product(j.getClientRef(), j.getProductId());
            } catch (OrderException e) {
                product = null;   // discarded since
            }
        }
        String next = switch (j.getStatus()) {
            case ProductDesignJob.RUNNING -> "Designing. Poll products_get_design_job (GET /api/connect/products/designs/{jobId}) "
                + "every 20 to 30 seconds; a design takes a few minutes.";
            case ProductDesignJob.READY -> "Show the images to the client. Then approve it (products_approve) or ask for a change "
                + "(products_request_change).";
            default -> null;
        };
        return new JobView(j.getId(), j.getOp(), j.getStatus(), j.getProductId(), running ? null : j.getError(),
            running ? null : j.getErrorStatus(), j.getCreatedAt(), j.getFinishedAt(), product, next);
    }

    // ------------------------------------------------------------ products

    public List<ProductView> products(String client) {
        return products.list(client, false).stream().map(p -> view(client, p)).toList();
    }

    public ProductView product(String client, String id) {
        return view(client, products.get(client, id));
    }

    /** Approves and publishes a draft (its proof is approved, so it can be ordered). Needs {@code orders:write}. */
    public ProductView approve(ConnectorPrincipal p, String id) {
        ordering.requireOrderScope(p);
        String client = p.clientUserId();
        requireIdle(client, id);
        return view(client, drafts.accept(client, id));
    }

    /** Renames the product; a blank name goes back to the default one. */
    public ProductView rename(String client, String id, String name) {
        return view(client, products.rename(client, id, name));
    }

    /** The photos the product can be shown on ("Show it on…"); fewer than two means there is no choice. */
    public List<ai.genesisbrands.fulfilment.photos.ProductPhotoService.PhotoChoice> photoChoices(String client, String id) {
        return products.photoChoices(client, id);
    }

    /** Shows the product on another photo; only its pictures change, never the design or the price. */
    public ProductView showOn(String client, String id, String photoId) {
        return view(client, products.showOn(client, id, photoId));
    }

    /** Throws away a draft that was never approved. Free. */
    public void discard(String client, String id) {
        requireIdle(client, id);
        drafts.discard(client, id);
    }

    private void requireIdle(String client, String id) {
        products.get(client, id);   // 404 unless it is the client's own
        if (jobs.existsByClientRefAndProductIdAndStatus(client, id, ProductDesignJob.RUNNING)) {
            throw OrderException.conflict("This product is being designed. Wait for that run to finish.");
        }
    }

    ProductView view(String client, ProductService.Product p) {
        List<Image> list = new ArrayList<>();
        long v = p.updatedAt() == null ? 0 : p.updatedAt().toEpochMilli();
        List<ImageRef> refs = refs(p);
        for (int i = 0; i < refs.size(); i++) {
            list.add(new Image(i, refs.get(i).kind(), "/api/connect/products/" + p.id() + "/images/" + i + "?v=" + v));
        }
        boolean designing = jobs.existsByClientRefAndProductIdAndStatus(client, p.id(), ProductDesignJob.RUNNING);
        return new ProductView(p.id(), p.name(), p.templateName(), p.templateId(), p.status(), p.options(),
            p.changesUsed(), p.changesIncluded(), p.changesUsed() >= p.changesIncluded(), p.outdated(), designing,
            list, pages(client, p), p.createdAt(), p.updatedAt(), p.leftOut(), p.changeNotCounted());
    }

    /** The page count of a book printed from the client's own file, or null. */
    private Integer pages(String client, ProductService.Product p) {
        if (p.madeFrom() == null || p.artworkAssetId() == null) return null;
        try {
            return images.pageCount(client, p.artworkAssetId());
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** One page (from 1) of a book printed from the client's own file, as a PNG. */
    public ImageFile page(String client, String productId, int number) {
        ProductService.Product p = products.get(client, productId);
        if (p.madeFrom() == null || p.artworkAssetId() == null) throw OrderException.notFound("This product has no pages to show.");
        try {
            return new ImageFile("image/png", images.page(client, p.artworkAssetId(), number, p.templateId()));
        } catch (IOException | org.springframework.web.server.ResponseStatusException e) {
            throw OrderException.notFound("No such page.");
        }
    }

    // ------------------------------------------------------------ images

    /** One picture of a product the client owns, by its index in {@link ProductView#images()}. */
    public ImageFile image(String client, String productId, int index) {
        ProductService.Product p = products.get(client, productId);
        List<ImageRef> refs = refs(p);
        if (index < 0 || index >= refs.size()) throw OrderException.notFound("No such image.");
        ImageRef r = refs.get(index);
        try {
            return switch (r.kind()) {
                case "two-up" -> new ImageFile("image/jpeg", images.twoUp(client, r.assetId()));
                case "mockup" -> new ImageFile("image/jpeg",
                    images.mockup(client, r.assetId(), r.templateId(), r.photoId(), r.colour(), null));
                case "design" -> new ImageFile("image/png", images.preview(client, r.assetId()));
                default -> {
                    ResourceService.ProofFile f = resources.preview(client, p.id());
                    yield new ImageFile(f.mime(), f.bytes());
                }
            };
        } catch (IOException e) {
            throw OrderException.notFound("That image is not available.");
        }
    }

    /** Where a picture comes from: the product's photos first (two-up, mockups), then the flat design or layout. */
    record ImageRef(String kind, String assetId, String templateId, String photoId, String colour) {}

    private static final Pattern TWO_UP = Pattern.compile("^/api/client/library/assets/([^/?]+)/two-up(?:\\?.*)?$");
    private static final Pattern MOCKUP =
        Pattern.compile("^/api/client/library/assets/([^/?]+)/mockups/([^/?]+)/([^/?]+)(?:\\?(.*))?$");
    private static final Pattern DESIGN = Pattern.compile("^/api/client/library/assets/([^/?]+)/preview(?:\\?.*)?$");
    private static final Pattern LAYOUT = Pattern.compile("^/api/client/products/([^/?]+)/preview(?:\\?.*)?$");

    static List<ImageRef> refs(ProductService.Product p) {
        List<ImageRef> out = new ArrayList<>();
        for (String url : p.photos() == null ? List.<String>of() : p.photos()) {
            if (url == null) continue;
            Matcher m = TWO_UP.matcher(url);
            if (m.matches()) {
                out.add(new ImageRef("two-up", m.group(1), null, null, null));
                continue;
            }
            m = MOCKUP.matcher(url);
            if (m.matches()) out.add(new ImageRef("mockup", m.group(1), m.group(2), m.group(3), param(m.group(4), "colour")));
        }
        String preview = p.previewUrl();
        if (preview != null) {
            Matcher m = DESIGN.matcher(preview);
            if (m.matches()) {
                out.add(new ImageRef("design", m.group(1), null, null, null));
            } else if (LAYOUT.matcher(preview).matches()) {
                out.add(new ImageRef("layout", null, null, null, null));
            }
        }
        return out;
    }

    private static String param(String query, String name) {
        if (query == null) return null;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    // ------------------------------------------------------------ helpers

    private String write(Map<String, Object> m) {
        try {
            return m.isEmpty() ? null : json.writeValueAsString(m);
        } catch (Exception e) {
            return null;
        }
    }

    private Map<String, Object> read(String s) {
        if (s == null || s.isBlank()) return Map.of();
        try {
            return json.readValue(s, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String str(Object o) {
        return o instanceof String s && !s.isBlank() ? s : null;
    }

    private static String clip(String s) {
        if (s == null || s.isBlank()) return null;
        return clipTo(s.trim(), 2000);
    }

    private static String clipTo(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
