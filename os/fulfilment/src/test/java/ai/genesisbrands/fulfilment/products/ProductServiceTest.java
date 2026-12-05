package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductUsage;
import ai.genesisbrands.fulfilment.ProductUsageRepository;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import ai.genesisbrands.service.ClientWorkspaceProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class ProductServiceTest {

    private final ClientResourceRepository resources = mock(ClientResourceRepository.class);
    private final ClientAssetRepository assets = mock(ClientAssetRepository.class);
    private final PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    private final ProductUsageRepository usages = mock(ProductUsageRepository.class);
    private final ObjectProvider<ClientBrandProvider> brands = mock(ObjectProvider.class);
    private final ObjectProvider<ClientWorkspaceProvider> spaces = mock(ObjectProvider.class);
    private final List<ProductUsage> stored = new ArrayList<>();
    private final List<ClientResource> rows = new ArrayList<>();
    private ClientBrand brand = brand("/api/assets/logo-1.png");
    private ProductService service;

    private static ClientBrand brand(String logo) {
        return new ClientBrand("Harbour & Co", "Made by the sea",
            List.of(new ClientBrand.Swatch("#2f5d50", "primary"), new ClientBrand.Swatch("#c8553d", "accent")),
            "Fraunces", "Inter", null, logo, "e1:EVOLVED:" + System.nanoTime());
    }

    @BeforeEach
    void setUp() {
        when(brands.getIfAvailable()).thenReturn(ref -> Optional.of(brand));
        when(spaces.getIfAvailable()).thenReturn(null);
        when(usages.findByResourceId(anyString())).thenAnswer(inv ->
            stored.stream().filter(u -> u.getResourceId().equals(inv.getArgument(0))).toList());
        when(usages.findByClientRef(anyString())).thenAnswer(inv -> List.copyOf(stored));
        when(usages.findByClientRefAndKitItem(anyString(), anyString())).thenAnswer(inv ->
            stored.stream().filter(u -> u.getKitItem().equals(inv.getArgument(1))).toList());
        when(usages.save(any())).thenAnswer(inv -> {
            ProductUsage u = inv.getArgument(0);
            if (!stored.contains(u)) stored.add(u);
            return u;
        });
        when(resources.findByClientRefOrderByCreatedAtDesc("c1")).thenAnswer(inv -> List.copyOf(rows));
        when(resources.findByIdAndClientRef(anyString(), any())).thenAnswer(inv ->
            rows.stream().filter(r -> r.getId().equals(inv.getArgument(0)) && "c1".equals(inv.getArgument(1))).findFirst());
        when(resources.save(any())).thenAnswer(inv -> {
            ClientResource r = inv.getArgument(0);
            if (r.getId() == null) r.setId("r" + rows.size());
            if (!rows.contains(r)) rows.add(r);
            return r;
        });
        PrintTemplate card = new PrintTemplate();
        card.setId("t-card");
        card.setName("Business card");
        card.setCategory("stationery");
        when(templates.findById("t-card")).thenReturn(Optional.of(card));
        service = new ProductService(resources, assets, templates, usages, brands, spaces);
    }

    private ClientResource row(String id, String status, String options) {
        ClientResource r = new ClientResource();
        r.setId(id);
        r.setClientRef("c1");
        r.setTemplateId("t-card");
        r.setStatus(status);
        r.setOptionsJson(options);
        r.setCreatedAt(Instant.now());
        rows.add(r);
        return r;
    }

    @Test
    void statusIsWhatTheClientSees() {
        assertEquals("DRAFT", ProductStatus.of(row("a", ClientResource.DRAFT, "{}"), Map.of()));
        assertEquals("READY", ProductStatus.of(row("b", ClientResource.PROOF_READY, "{}"), Map.of()));
        assertEquals("READY", ProductStatus.of(row("c", ClientResource.APPROVED, "{}"), Map.of()));
        Map<String, Object> perk = Map.of("kitItemId", "i1", "freeQty", 100);
        assertEquals("INCLUDED", ProductStatus.of(row("d", ClientResource.APPROVED, "{}"), perk));
        assertEquals("ORDERED", ProductStatus.of(row("e", ClientResource.ORDERED, "{}"), perk));
        ClientResource retired = row("f", ClientResource.ORDERED, "{}");
        retired.setRetiredAt(Instant.now());
        assertEquals("RETIRED", ProductStatus.of(retired, Map.of()));
        assertEquals("DRAFT", ProductStatus.of(row("g", ClientResource.DRAFT, "{}"), Map.of("kitItemId", "i1", "freeQty", 0)),
            "a perk without a free quantity is not an included product");
    }

    @Test
    void versionsChangeOnlyForTheItemThatChanged() {
        Map<String, String> before = BrandKitVersions.of(brand("/api/assets/logo-1.png"));
        Map<String, String> after = BrandKitVersions.of(brand("/api/assets/logo-2.png"));
        assertEquals(List.of("logo", "colours", "typography", "words"), List.copyOf(before.keySet()));
        assertNotEquals(before.get("logo"), after.get("logo"));
        assertEquals(before.get("colours"), after.get("colours"), "the brand version string is not part of any item");
        assertEquals(before.get("words"), after.get("words"));
        ClientBrand bare = new ClientBrand("Harbour", null, List.of(), null, null, null, null, "v");
        assertEquals(List.of("words"), List.copyOf(BrandKitVersions.of(bare).keySet()), "missing items are left out");
    }

    @Test
    void aNewLogoMarksTheProductOutdatedForTheLogoOnly() {
        ClientResource r = row("r1", ClientResource.APPROVED, "{\"quantity\":250}");
        service.pinUsages(r);
        assertEquals(4, stored.size());
        ProductService.Product p = service.get("c1", "r1");
        assertFalse(p.outdated());
        assertEquals("READY", p.status());
        assertEquals(250, p.options().get("quantity"));

        brand = brand("/api/assets/logo-2.png");
        p = service.get("c1", "r1");
        assertTrue(p.outdated());
        assertEquals(List.of("logo"), p.usages().stream().filter(u -> !u.current()).map(ProductService.Usage::item).toList());

        service.pinUsages(r); // a fresh proof re-pins
        assertFalse(service.get("c1", "r1").outdated());
        assertEquals(4, stored.size(), "re-pinning updates the links in place");
    }

    @Test
    void retiringTakesItOffTheShelfAndOutOfUsageCounts() {
        service.pinUsages(row("r1", ClientResource.DRAFT, "{}"));
        service.pinUsages(row("r2", ClientResource.DRAFT, "{}"));
        assertEquals(2, service.usageCounts("c1").get("logo"));
        assertEquals("RETIRED", service.retire("c1", "r1").status());
        assertEquals(List.of("r2"), service.list("c1", false).stream().map(ProductService.Product::id).toList());
        assertEquals(2, service.list("c1", true).size());
        assertEquals(List.of("r2"), service.usedIn("c1", "logo"));
        assertEquals("DRAFT", service.restore("c1", "r1").status());
        assertEquals(2, service.usedIn("c1", "logo").size());
    }

    @Test
    void aClientNamesAProductAndCanGoBackToTheDefault() {
        row("r1", ClientResource.APPROVED, "{}");
        assertEquals("Business card", service.get("c1", "r1").name());
        assertEquals("Cards for the shop", service.rename("c1", "r1", "  Cards   for the shop ").name());
        assertEquals("Cards for the shop", service.list("c1", false).get(0).name());
        assertEquals("Business card", service.rename("c1", "r1", " ").name(), "an empty name goes back to the default");
        assertThrows(OrderException.class, () -> service.rename("c1", "r1", "x".repeat(81)));
    }

    @Test
    void aBookIsNamedForWhatItHoldsNotWhatItIs() {
        PrintTemplate book = new PrintTemplate();
        book.setName("Premium hardcover photo book");
        book.setPrintSpecJson("{\"accepts\":[\"brand-book\"],\"productName\":\"Premium {made}\"}");
        ClientAsset file = new ClientAsset();
        file.setLabel("Brand book - Evolved");
        assertEquals("Premium brand book", ProductService.defaultName(book, file));
        book.setPrintSpecJson("{\"accepts\":[\"brand-book\"]}");
        assertEquals("Brand book - Evolved", ProductService.defaultName(book, file), "no product name: the file's own label");
        assertEquals("Premium hardcover photo book", ProductService.defaultName(book, null));
    }

    @Test
    void artworkSidesComeFromItsFaceFiles() {
        ClientAsset two = new ClientAsset();
        two.setFormatsJson("[{\"key\":\"png\"},{\"key\":\"face-front\"},{\"key\":\"print-png-front\"},{\"key\":\"face-back\"},{\"key\":\"faces\"}]");
        assertEquals(List.of("front", "back"), ProductService.sides(two));
        ClientAsset one = new ClientAsset();
        one.setFormatsJson("[{\"key\":\"png\"},{\"key\":\"pdf\"}]");
        assertEquals(List.of("front"), ProductService.sides(one));
        assertEquals(List.of(), ProductService.sides(null));
    }

    @Test
    void migrationTurnsOnlyUnusedPrintableTemplateAssetsIntoProducts() {
        PrintTemplate digital = new PrintTemplate();
        digital.setId("t-sig");
        digital.setDigitalOnly(true);
        when(templates.findById("t-sig")).thenReturn(Optional.of(digital));
        ClientAsset card = asset("a1", "t-card", ClientAsset.STAGE_READY);
        ClientAsset taken = asset("a2", "t-card", ClientAsset.STAGE_READY);
        ClientAsset draft = asset("a3", "t-card", ClientAsset.STAGE_DRAFT);
        ClientAsset signature = asset("a4", "t-sig", ClientAsset.STAGE_READY);
        when(assets.findByTemplateIdIsNotNull()).thenReturn(List.of(card, taken, draft, signature));
        ClientResource existing = row("r0", ClientResource.ORDERED, "{}");
        existing.setAssetId("a2");
        when(resources.findByAssetIdIsNotNull()).thenAnswer(inv -> rows.stream().filter(r -> r.getAssetId() != null).toList());

        ProductService.Migration dry = service.migrateTemplateAssets(true);
        assertEquals(List.of("a1"), dry.assetIds());
        assertEquals(1, rows.size(), "a dry run changes nothing");

        ProductService.Migration done = service.migrateTemplateAssets(false);
        assertEquals(List.of("a1"), done.assetIds());
        ClientResource made = rows.get(1);
        assertEquals("a1", made.getAssetId());
        assertEquals("ws-1", made.getWorkspaceId());
        assertEquals(card.getCreatedAt(), made.getCreatedAt());
        assertNotNull(stored.stream().filter(u -> u.getResourceId().equals(made.getId())).findFirst().orElse(null));
        assertEquals(List.of(), service.migrateTemplateAssets(false).assetIds(), "a second run finds nothing");
    }

    private static ClientAsset asset(String id, String templateId, String stage) {
        ClientAsset a = new ClientAsset();
        a.setId(id);
        a.setClientRef("c1");
        a.setTemplateId(templateId);
        a.setStage(stage);
        a.setWorkspaceId("ws-1");
        a.setCreatedAt(Instant.parse("2026-11-01T10:00:00Z"));
        return a;
    }
}
