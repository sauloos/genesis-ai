package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorKey;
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
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The connector's product design jobs: scoping, charging, gating and status transitions. No AI runs. */
class ConnectorProductDesignsTest {

    static final Instant NOW = Instant.parse("2026-12-03T10:00:00Z");

    ProductDrafts drafts;
    ProductService products;
    ResourceService resources;
    PrintTemplateRepository templates;
    FulfilmentClientApi api;
    ProductDesignJobRepository jobs;
    AgentCatalogService catalog;
    ConnectorOrdering ordering;
    DesignImages images;
    /** Runs queued here until {@link #runQueued()}, so a test can see RUNNING first. */
    final List<Runnable> queued = new ArrayList<>();
    final Map<String, ProductDesignJob> rows = new LinkedHashMap<>();
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    ConnectorProductDesigns designs;

    final ConnectorPrincipal alice = new ConnectorPrincipal("key-a", "alice app", ConnectorKey.SCOPE_CLIENT, "alice");
    final ConnectorPrincipal bob = new ConnectorPrincipal("key-b", "bob app", ConnectorKey.SCOPE_CLIENT, "bob");

    @BeforeEach
    void setUp() {
        drafts = mock(ProductDrafts.class);
        products = mock(ProductService.class);
        resources = mock(ResourceService.class);
        templates = mock(PrintTemplateRepository.class);
        api = mock(FulfilmentClientApi.class);
        jobs = fakeJobs();
        catalog = mock(AgentCatalogService.class);
        ordering = mock(ConnectorOrdering.class);
        images = mock(DesignImages.class);
        designs = build();
        when(templates.findById("t-tee")).thenReturn(Optional.of(template("t-tee", null)));
        when(drafts.setup(anyString(), eq("t-tee"))).thenReturn(setup("t-tee", true));
        when(resources.allowance(anyString())).thenReturn(Optional.of(new DesignAllowance.Allowance(3, 5, true)));
    }

    private ConnectorProductDesigns build() {
        return new ConnectorProductDesigns(drafts, products, resources, templates, api, jobs, catalog, ordering, images,
            queued::add, clock);
    }

    /** An in-memory job table behind the repository's methods. */
    private ProductDesignJobRepository fakeJobs() {
        ProductDesignJobRepository r = mock(ProductDesignJobRepository.class);
        when(r.save(any())).thenAnswer(inv -> {
            ProductDesignJob j = inv.getArgument(0);
            if (j.getId() == null) j.setId(UUID.randomUUID().toString());
            if (j.getCreatedAt() == null) j.setCreatedAt(clock.instant());
            rows.put(j.getId(), j);
            return j;
        });
        when(r.findByIdAndClientRef(anyString(), anyString())).thenAnswer(inv -> Optional.ofNullable(rows.get(inv.<String>getArgument(0)))
            .filter(j -> j.getClientRef().equals(inv.getArgument(1))));
        when(r.findTop50ByClientRefOrderByCreatedAtDesc(anyString())).thenAnswer(inv -> rows.values().stream()
            .filter(j -> j.getClientRef().equals(inv.getArgument(0)))
            .sorted(Comparator.comparing(ProductDesignJob::getCreatedAt).reversed()).toList());
        when(r.existsByClientRefAndProductIdAndStatus(anyString(), anyString(), anyString())).thenAnswer(inv -> rows.values().stream()
            .anyMatch(j -> j.getClientRef().equals(inv.getArgument(0)) && inv.getArgument(1).equals(j.getProductId())
                && j.getStatus().equals(inv.getArgument(2))));
        return r;
    }

    private void runQueued() {
        List<Runnable> now = new ArrayList<>(queued);
        queued.clear();
        now.forEach(Runnable::run);
    }

    static PrintTemplate template(String id, String producedBy) {
        PrintTemplate t = new PrintTemplate();
        t.setId(id);
        t.setName("T-shirt");
        t.setActive(true);
        t.setProducedBy(producedBy);
        return t;
    }

    static ProductDrafts.Setup setup(String templateId, boolean designable) {
        return new ProductDrafts.Setup(templateId, "T-shirt", "apparel", "A4", List.of(new ProductDrafts.Side("front", "Front", "A4")),
            List.of(Map.of("key", "navy")), designable, 3L, 5, List.of());
    }

    static ProductService.Product product(String id, String status, int changesUsed) {
        return new ProductService.Product(id, "Logo tee", "t-tee", "T-shirt", "apparel", status, status, "a1", List.of("front"),
            List.of(), "/api/client/library/assets/a1/preview", List.of("/api/client/library/assets/a1/two-up?v=1",
            "/api/client/library/assets/a1/mockups/t-tee/p1?v=1&colour=Navy%20Blue"), Map.of("colour", "navy"), 0, List.of(),
            false, null, NOW, NOW, List.of(), changesUsed, ProductDrafts.CHANGES_INCLUDED);
    }

    // ------------------------------------------------------------ status transitions + charging

    @Test
    void aStartedDesignRunsThroughTheShopPipelineWithTheConnectorOriginAndEndsReady() {
        when(drafts.create(eq("alice"), eq("t-tee"), eq("navy"), isNull(), eq("organic"), eq("Make it playful"), any()))
            .thenReturn(product("r1", "DRAFT", 0));
        when(products.get("alice", "r1")).thenReturn(product("r1", "DRAFT", 0));

        var started = designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", "navy", null, "organic", "Make it playful"));
        assertEquals(ProductDesignJob.RUNNING, started.status());
        assertNull(started.product());
        verify(drafts, never()).create(any(), any(), any(), any(), any(), any(), any());

        runQueued();

        ArgumentCaptor<ArtDirection> dir = ArgumentCaptor.forClass(ArtDirection.class);
        verify(drafts).create(eq("alice"), eq("t-tee"), eq("navy"), isNull(), eq("organic"), eq("Make it playful"), dir.capture());
        assertEquals(ArtDirection.CONNECTOR, dir.getValue().origin());
        var done = designs.job("alice", started.jobId());
        assertEquals(ProductDesignJob.READY, done.status());
        assertEquals("r1", done.productId());
        assertEquals("r1", done.product().id());
        assertEquals(3, done.product().images().size());
        assertEquals(NOW, done.finishedAt());
        assertEquals("key-a", rows.get(started.jobId()).getConnectorKeyId());
        assertTrue(rows.get(started.jobId()).getUsesDesign());
    }

    @Test
    void aRefusedRunEndsFailedWithItsStatusAndMessage() {
        when(drafts.create(any(), any(), any(), any(), any(), any(), any()))
            .thenThrow(new OrderException(429, "You have used this month's 5 designs."));
        var started = designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
        runQueued();
        var failed = designs.job("alice", started.jobId());
        assertEquals(ProductDesignJob.FAILED, failed.status());
        assertEquals(429, failed.errorStatus());
        assertEquals("You have used this month's 5 designs.", failed.error());
    }

    @Test
    void anUnexpectedErrorEndsFailedWith500WithoutLeakingIt() {
        when(drafts.create(any(), any(), any(), any(), any(), any(), any())).thenThrow(new IllegalStateException("secret stack"));
        var started = designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
        runQueued();
        var failed = designs.job("alice", started.jobId());
        assertEquals(500, failed.errorStatus());
        assertFalse(failed.error().contains("secret"));
    }

    @Test
    void aRunCutOffByARestartIsShownFailedAfterThirtyMinutes() {
        var started = designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
        queued.clear();   // the run never happens
        clock = Clock.fixed(NOW.plus(ConnectorProductDesigns.STALE_AFTER).plusSeconds(1), ZoneOffset.UTC);
        designs = build();
        var stale = designs.job("alice", started.jobId());
        assertEquals(ProductDesignJob.FAILED, stale.status());
        assertEquals(500, stale.errorStatus());
    }

    @Test
    void noDesignsLeftIsRefusedWith429BeforeAnyJobIsSaved() {
        when(resources.allowance("alice")).thenReturn(Optional.of(new DesignAllowance.Allowance(0, 5, true)));
        OrderException e = assertThrows(OrderException.class,
            () -> designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null)));
        assertEquals(429, e.status());
        assertTrue(rows.isEmpty());
        assertTrue(queued.isEmpty());
    }

    @Test
    void runningDesignsReserveTheAllowanceSoParallelCallsCannotOverspend() {
        when(resources.allowance("alice")).thenReturn(Optional.of(new DesignAllowance.Allowance(1, 5, true)));
        designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
        OrderException e = assertThrows(OrderException.class,
            () -> designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null)));
        assertEquals(429, e.status());
    }

    @Test
    void anUnlimitedClientIsStillCappedAtTwoRunsAtOnce() {
        when(resources.allowance("alice")).thenReturn(Optional.empty());
        designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
        designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
        OrderException e = assertThrows(OrderException.class,
            () -> designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null)));
        assertEquals(429, e.status());
        // Another client is not affected by Alice's runs.
        designs.start(bob, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
    }

    @Test
    void anIncludedChangeDoesNotNeedADesignLeftButAPaidOneDoes() {
        when(resources.allowance("alice")).thenReturn(Optional.of(new DesignAllowance.Allowance(0, 5, true)));
        when(products.get("alice", "r1")).thenReturn(product("r1", "DRAFT", 1));
        var included = designs.change(alice, "r1", "Bigger logo");
        assertFalse(rows.get(included.jobId()).getUsesDesign());
        when(drafts.change(eq("alice"), eq("r1"), eq("Bigger logo"), any())).thenReturn(product("r1", "DRAFT", 2));
        runQueued();
        ArgumentCaptor<ArtDirection> dir = ArgumentCaptor.forClass(ArtDirection.class);
        verify(drafts).change(eq("alice"), eq("r1"), eq("Bigger logo"), dir.capture());
        assertEquals(ArtDirection.CONNECTOR, dir.getValue().origin());
        assertEquals(ProductDesignJob.READY, designs.job("alice", included.jobId()).status());

        when(products.get("alice", "r1")).thenReturn(product("r1", "DRAFT", 2));
        OrderException e = assertThrows(OrderException.class, () -> designs.change(alice, "r1", "Smaller again"));
        assertEquals(429, e.status());
    }

    @Test
    void oneChangeAtATimePerProductAndNoneOnAnOrderedProduct() {
        when(products.get("alice", "r1")).thenReturn(product("r1", "DRAFT", 0));
        designs.change(alice, "r1", "Bigger logo");
        assertEquals(409, assertThrows(OrderException.class, () -> designs.change(alice, "r1", "And blue")).status());
        assertEquals(409, assertThrows(OrderException.class, () -> designs.discard("alice", "r1")).status());

        when(products.get("alice", "r2")).thenReturn(product("r2", "ORDERED", 0));
        assertEquals(409, assertThrows(OrderException.class, () -> designs.change(alice, "r2", "x")).status());
        assertEquals(400, assertThrows(OrderException.class, () -> designs.change(alice, "r1", "  ")).status());
    }

    // ------------------------------------------------------------ scoping

    @Test
    void oneClientNeverSeesAnothersJobsOrProducts() {
        var started = designs.start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, null));
        assertEquals(404, assertThrows(OrderException.class, () -> designs.job("bob", started.jobId())).status());
        assertTrue(designs.jobs("bob").isEmpty());
        assertEquals(1, designs.jobs("alice").size());

        when(products.get("bob", "r1")).thenThrow(OrderException.notFound("Product not found."));
        assertEquals(404, assertThrows(OrderException.class, () -> designs.product("bob", "r1")).status());
        assertEquals(404, assertThrows(OrderException.class, () -> designs.change(bob, "r1", "mine now")).status());
        assertEquals(404, assertThrows(OrderException.class, () -> designs.image("bob", "r1", 0)).status());
        assertEquals(404, assertThrows(OrderException.class, () -> designs.discard("bob", "r1")).status());
        verify(drafts, never()).change(eq("bob"), any(), any(), any());
        verify(drafts, never()).discard(eq("bob"), any());
    }

    // ------------------------------------------------------------ gating

    @Test
    void aProductWhoseAgentIsNotOfferedToClientsIsHiddenAndCannotBeStarted() {
        when(templates.findById("t-card")).thenReturn(Optional.of(template("t-card", "stationery")));
        when(catalog.isAvailableForCustomerTools("stationery")).thenReturn(false);
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Agent not available: stationery"))
            .when(catalog).requireAvailableForCustomerTools("stationery");

        assertFalse(designs.offered(template("t-card", "stationery")));
        assertTrue(designs.offered(template("t-tee", null)));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
            () -> designs.start(alice, new ConnectorProductDesigns.StartRequest("t-card", null, null, null, null)));
        assertEquals(404, e.getStatusCode().value());
        assertTrue(rows.isEmpty());

        when(catalog.isAvailableForCustomerTools("stationery")).thenReturn(true);
        assertTrue(designs.offered(template("t-card", "stationery")));
    }

    @Test
    void theCatalogueListsOfferedTemplatesWithTheirChoicesAndTheDesignsLeft() {
        when(api.templates(eq("alice"), any())).thenAnswer(inv -> {
            Predicate<PrintTemplate> allowed = inv.getArgument(1);
            List<FulfilmentClientApi.TemplateView> out = new ArrayList<>();
            if (allowed.test(template("t-tee", null))) {
                out.add(new FulfilmentClientApi.TemplateView("t-tee", "T-shirt", "apparel", "tshirt", Map.of(),
                    new BigDecimal("19.00"), "USD"));
            }
            return out;
        });
        var c = designs.catalogue("alice");
        assertEquals(1, c.products().size());
        assertTrue(c.products().get(0).takesNote());
        assertEquals(3L, c.designsRemaining());
        assertEquals(5, c.designsPerMonth());
        assertEquals(ProductDrafts.CHANGES_INCLUDED, c.changesIncluded());
    }

    @Test
    void anUnknownOrInactiveTemplateIs404() {
        when(templates.findById("nope")).thenReturn(Optional.empty());
        assertEquals(404, assertThrows(OrderException.class,
            () -> designs.start(alice, new ConnectorProductDesigns.StartRequest("nope", null, null, null, null))).status());
        assertEquals(400, assertThrows(OrderException.class,
            () -> designs.start(alice, new ConnectorProductDesigns.StartRequest(" ", null, null, null, null))).status());
    }

    // ------------------------------------------------------------ approve

    @Test
    void approvingNeedsTheOrdersScope() {
        when(products.get("alice", "r1")).thenReturn(product("r1", "DRAFT", 0));
        when(ordering.requireOrderScope(alice)).thenThrow(new OrderException(403, "This key cannot order."));
        assertEquals(403, assertThrows(OrderException.class, () -> designs.approve(alice, "r1")).status());
        verify(drafts, never()).accept(any(), any());
    }

    @Test
    void approvingWithTheScopePublishesTheDraft() {
        when(products.get("alice", "r1")).thenReturn(product("r1", "DRAFT", 0));
        when(drafts.accept("alice", "r1")).thenReturn(product("r1", "READY", 0));
        assertEquals("READY", designs.approve(alice, "r1").status());
    }

    // ------------------------------------------------------------ images

    @Test
    void imagesComeFromThePhotosThenTheFlatDesign() throws Exception {
        var refs = ConnectorProductDesigns.refs(product("r1", "DRAFT", 0));
        assertEquals(List.of("two-up", "mockup", "design"), refs.stream().map(ConnectorProductDesigns.ImageRef::kind).toList());
        assertEquals("t-tee", refs.get(1).templateId());
        assertEquals("p1", refs.get(1).photoId());
        assertEquals("Navy Blue", refs.get(1).colour());

        when(products.get("alice", "r1")).thenReturn(product("r1", "DRAFT", 0));
        when(images.mockup("alice", "a1", "t-tee", "p1", "Navy Blue", null)).thenReturn(new byte[]{1, 2});
        var f = designs.image("alice", "r1", 1);
        assertEquals("image/jpeg", f.mime());
        assertEquals(2, f.bytes().length);
        assertEquals(404, assertThrows(OrderException.class, () -> designs.image("alice", "r1", 3)).status());
    }
}
