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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class StarterKitServiceImplTest {

    private final StarterKitRepository kits = mock(StarterKitRepository.class);
    private final StarterKitItemRepository items = mock(StarterKitItemRepository.class);
    private final StarterKitApplicationRepository applications = mock(StarterKitApplicationRepository.class);
    private final PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    private final ClientResourceRepository resources = mock(ClientResourceRepository.class);
    private final ObjectProvider<StarterKitSelector> selector = mock(ObjectProvider.class);
    private final ObjectProvider<KitAssetGenerator> generator = mock(ObjectProvider.class);
    private final ObjectProvider<ai.genesisbrands.service.AgentCatalogService> catalog = mock(ObjectProvider.class);
    private final StarterKitServiceImpl service =
        new StarterKitServiceImpl(kits, items, applications, templates, resources, selector, generator, catalog);
    private final List<StarterKitApplication> saved = new ArrayList<>();
    private StarterKit kit;

    @BeforeEach
    void setUp() {
        kit = new StarterKit();
        kit.setId("k1");
        kit.setActive(true);
        kit.setPackageCodesJson("[\"package.basic\"]");
        when(kits.findById("k1")).thenReturn(Optional.of(kit));
        when(kits.findByActiveTrue()).thenReturn(List.of(kit));
        when(selector.getIfAvailable(any())).thenAnswer(inv -> StarterKitSelector.ALL);
        when(generator.getIfAvailable()).thenReturn(null);
        when(applications.saveAndFlush(any())).thenAnswer(inv -> {
            saved.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(applications.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(applications.findByClientRefAndKitId(any(), any())).thenAnswer(inv -> List.copyOf(saved));
        when(resources.save(any())).thenAnswer(inv -> {
            ClientResource r = inv.getArgument(0);
            r.setId("res-" + saved.size());
            return r;
        });
        when(items.findByKitIdOrderBySortOrderAsc("k1")).thenReturn(List.of(
            item("i1", "t-card", StarterKitItem.DRAFT, 100),
            item("i2", "t-sig", StarterKitItem.DIGITAL, 0)));
        template("t-card", "stationery", true);
        template("t-sig", "office-templates", true);
    }

    private StarterKitItem item(String id, String templateId, String kind, int freeQty) {
        StarterKitItem i = new StarterKitItem();
        i.setId(id);
        i.setKitId("k1");
        i.setTemplateId(templateId);
        i.setKind(kind);
        i.setFreeQty(freeQty);
        return i;
    }

    private void template(String id, String producedBy, boolean active) {
        PrintTemplate t = new PrintTemplate();
        t.setId(id);
        t.setProducedBy(producedBy);
        t.setActive(active);
        when(templates.findById(id)).thenReturn(Optional.of(t));
    }

    @Test
    void digitalItemOfASlotAgentIsDeliveredByTheEngagementNotGenerated() throws Exception {
        var svc = mock(ai.genesisbrands.service.AgentCatalogService.class);
        var entry = mock(ai.genesisbrands.service.AgentCatalogService.AgentCatalogEntry.class);
        when(entry.agentId()).thenReturn("logo");
        when(entry.outputMode()).thenReturn(ai.genesisbrands.platform.OutputMode.SLOT);
        when(svc.listCatalog()).thenReturn(List.of(entry));
        when(catalog.getIfAvailable()).thenReturn(svc);
        KitAssetGenerator g = mock(KitAssetGenerator.class);
        when(generator.getIfAvailable()).thenReturn(g);
        template("t-sig", "logo", true);
        service.apply("c1", "k1");
        assertEquals(StarterKitApplication.DONE, saved.get(1).getStatus());
        org.mockito.Mockito.verify(g, org.mockito.Mockito.never()).generate(any(), any(), any());
    }

    @Test
    void kitsForMatchesPackageCodes() {
        assertEquals(1, service.kitsFor("package.basic").size());
        assertTrue(service.kitsFor("package.medium").isEmpty());
        assertTrue(service.kitsFor(null).isEmpty());
    }

    @Test
    void createsDraftResourceAndRecordsDigitalAsPending() {
        List<String> created = service.apply("c1", "k1");
        assertEquals(1, created.size()); // only the DRAFT resource; DIGITAL waits for a generator
        assertEquals(2, saved.size());
        assertEquals(StarterKitApplication.DONE, saved.get(0).getStatus());
        assertEquals(StarterKitApplication.PENDING, saved.get(1).getStatus());
    }

    @Test
    void applyingTwiceCreatesNothingNew() {
        service.apply("c1", "k1");
        assertTrue(service.apply("c1", "k1").isEmpty());
        assertEquals(2, saved.size());
    }

    @Test
    void generatorCompletesPendingItemsAndFailuresAreRetried() throws Exception {
        KitAssetGenerator g = mock(KitAssetGenerator.class);
        when(g.generate(any(), any(), any())).thenThrow(new IllegalStateException("agent down"));
        when(generator.getIfAvailable()).thenReturn(g);
        service.apply("c1", "k1");
        assertEquals(StarterKitApplication.FAILED, saved.get(1).getStatus());

        org.mockito.Mockito.doReturn("asset-9").when(g).generate(any(), any(), any());
        List<String> second = service.apply("c1", "k1");
        assertEquals(List.of("asset-9"), second);
        assertEquals(StarterKitApplication.DONE, saved.get(1).getStatus());
        assertEquals("asset-9", saved.get(1).getAssetId());
    }

    @Test
    void reApplyRetriesFailedDigitalRowsAndLeavesDoneOnesAlone() throws Exception {
        KitAssetGenerator g = mock(KitAssetGenerator.class);
        when(g.generate(any(), any(), any())).thenThrow(new IllegalStateException("Template t-sig cannot be designed"));
        when(generator.getIfAvailable()).thenReturn(g);
        service.apply("c1", "k1");
        StarterKitApplication row = saved.get(1);
        assertEquals(StarterKitApplication.FAILED, row.getStatus());

        // A later apply tries the failed row again, once, and keeps the same row (no duplicate).
        org.mockito.Mockito.doReturn("asset-1").when(g).generate(any(), any(), any());
        assertEquals(List.of("asset-1"), service.apply("c1", "k1"));
        assertEquals(StarterKitApplication.DONE, row.getStatus());
        assertEquals(2, saved.size());

        // Once DONE it is never generated again.
        org.mockito.Mockito.clearInvocations(g);
        assertTrue(service.apply("c1", "k1").isEmpty());
        org.mockito.Mockito.verify(g, org.mockito.Mockito.never()).generate(any(), any(), any());
        assertEquals(2, saved.size());
    }

    @Test
    void selectorCanOnlyNarrow() {
        StarterKitItem stranger = item("x", "t-card", StarterKitItem.DRAFT, 0);
        when(selector.getIfAvailable(any())).thenReturn((c, k, all) -> List.of(all.get(1), stranger));
        service.apply("c1", "k1");
        assertEquals(1, saved.size());
        assertEquals("i2", saved.get(0).getItemId());
    }

    @Test
    void inactiveKitAndInactiveTemplatesAreSkipped() {
        template("t-card", "stationery", false);
        service.apply("c1", "k1");
        assertEquals(1, saved.size()); // only the DIGITAL item
        kit.setActive(false);
        assertTrue(service.apply("c2", "k1").isEmpty());
    }
}
