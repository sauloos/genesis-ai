package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KitItemRemovalTest {

    private final ClientAssetRepository assets = mock(ClientAssetRepository.class);
    private final ClientResourceRepository resources = mock(ClientResourceRepository.class);
    private final ProductService products = mock(ProductService.class);
    private final KitItemRemoval removal = new KitItemRemoval(assets, resources, products);
    private ClientAsset logo;

    @BeforeEach
    void setUp() {
        logo = asset("logo", null, "DESIGN", null);
        when(assets.findByIdAndClientRef("logo", "c1")).thenReturn(Optional.of(logo));
        // A tee's artwork was made from the logo; another client's derived asset must not count.
        when(assets.findByDerivedFrom("logo")).thenReturn(List.of(asset("tee-art", "logo", "DESIGN", "t-tee"),
            withClient(asset("other-art", "logo", "DESIGN", "t-mug"), "c2")));
        when(resources.findByClientRefOrderByCreatedAtDesc("c1")).thenReturn(List.of(
            resource("r-tee", "tee-art", null),
            resource("r-old", "tee-art", Instant.now()),
            resource("r-card", "card-art", null)));
        when(products.get("c1", "r-tee")).thenReturn(product("r-tee", "Logo tee"));
    }

    @Test
    void theCheckNamesOnlyLiveProductsPrintingTheItemOrItsDerivatives() {
        KitItemRemoval.Check c = removal.check("c1", "logo");
        assertEquals(List.of(new KitItemRemoval.UsingProduct("r-tee", "Logo tee", "READY")), c.products());
    }

    @Test
    void removingAnItemProductsUseIsRefusedUntilTheClientRetiresThem() {
        assertThrows(OrderException.class, () -> removal.remove("c1", "logo", false, null));
        verify(products, never()).retire(anyString(), anyString());
        verify(assets, never()).save(any());
    }

    @Test
    void aStaleCountChangesNothing() {
        assertThrows(OrderException.class, () -> removal.remove("c1", "logo", true, 2));
        verify(products, never()).retire(anyString(), anyString());
        verify(assets, never()).save(any());
    }

    @Test
    void retiringArchivesTheItemAndNeverDeletesIt() {
        removal.remove("c1", "logo", true, 1);
        verify(products).retire("c1", "r-tee");
        verify(assets).save(logo);
        assertEquals(ClientAsset.STAGE_ARCHIVED, logo.getStage());
        verify(assets, never()).delete(any());
    }

    @Test
    void anUnusedItemIsArchivedStraightAway() {
        ClientAsset flyer = asset("flyer", null, "DESIGN", null);
        when(assets.findByIdAndClientRef("flyer", "c1")).thenReturn(Optional.of(flyer));
        removal.remove("c1", "flyer", false, null);
        assertEquals(ClientAsset.STAGE_ARCHIVED, flyer.getStage());
    }

    @Test
    void anotherClientsItemAndADraftAreRefused() {
        assertThrows(OrderException.class, () -> removal.check("c1", "nope"));
        ClientAsset draft = asset("d", null, ClientAsset.STAGE_DRAFT, "t-tee");
        when(assets.findByIdAndClientRef("d", "c1")).thenReturn(Optional.of(draft));
        assertThrows(OrderException.class, () -> removal.remove("c1", "d", true, 0));
    }

    private static ClientAsset asset(String id, String derivedFrom, String stage, String templateId) {
        ClientAsset a = new ClientAsset();
        a.setId(id);
        a.setClientRef("c1");
        a.setLabel(id);
        a.setDerivedFrom(derivedFrom);
        a.setStage(stage);
        a.setTemplateId(templateId);
        return a;
    }

    private static ClientAsset withClient(ClientAsset a, String clientRef) {
        a.setClientRef(clientRef);
        return a;
    }

    private static ClientResource resource(String id, String assetId, Instant retiredAt) {
        ClientResource r = new ClientResource();
        r.setId(id);
        r.setClientRef("c1");
        r.setAssetId(assetId);
        r.setRetiredAt(retiredAt);
        return r;
    }

    private static ProductService.Product product(String id, String name) {
        return new ProductService.Product(id, name, "t-tee", "T-shirt", "apparel", "READY", "PROOF_READY", "tee-art",
            List.of("front"), List.of(), null, List.of(), Map.of(), 0, List.of(), false, null, Instant.now(), Instant.now());
    }
}
