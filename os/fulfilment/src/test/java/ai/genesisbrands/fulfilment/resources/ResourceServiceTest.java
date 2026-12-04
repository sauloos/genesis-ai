package ai.genesisbrands.fulfilment.resources;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.LayoutRenderer;
import ai.genesisbrands.fulfilment.PricingService;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PricingService.QuoteLine;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResourceServiceTest {

    static final String ME = "client-1";
    static final String OTHER = "client-2";

    ClientResourceRepository resources = mock(ClientResourceRepository.class);
    ClientAssetRepository assets = mock(ClientAssetRepository.class);
    PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    ShippingAddressRepository addresses = mock(ShippingAddressRepository.class);
    ClientAssetStore store = mock(ClientAssetStore.class);
    PricingService pricing = mock(PricingService.class);
    PrintOrderService orders = mock(PrintOrderService.class);
    ResourceBrandTokens brand = mock(ResourceBrandTokens.class);
    @SuppressWarnings("unchecked")
    ObjectProvider<LayoutRenderer> renderer = mock(ObjectProvider.class);
    LayoutRenderer layout = mock(LayoutRenderer.class);
    ResourceService service;
    PrintTemplate template;
    ClientResource resource;

    @BeforeEach
    void setUp() throws Exception {
        service = new ResourceService(resources, assets, templates, addresses, store, pricing, orders, brand, renderer);
        template = new PrintTemplate();
        template.setId("t1");
        template.setName("Business card");
        template.setActive(true);
        template.setOptionsSchemaJson("{\"sizes\":[{\"key\":\"std\",\"label\":\"Standard\"}],"
            + "\"stocks\":[{\"key\":\"matte\"}],\"quantityTiers\":[50,100]}");
        when(templates.findById("t1")).thenReturn(Optional.of(template));
        resource = new ClientResource();
        resource.setId("r1");
        resource.setClientRef(ME);
        resource.setAssetId("a1");
        resource.setTemplateId("t1");
        resource.setOptionsJson("{}");
        when(resources.findByIdAndClientRef("r1", ME)).thenReturn(Optional.of(resource));
        when(resources.findByIdAndClientRef("r1", OTHER)).thenReturn(Optional.empty());
        when(resources.save(any(ClientResource.class))).thenAnswer(i -> i.getArgument(0));
        when(store.get(anyString(), anyString())).thenThrow(new java.io.IOException("missing"));
        when(brand.forClient(anyString())).thenReturn(Map.of());
        when(renderer.getIfAvailable()).thenReturn(layout);
        when(layout.render(any())).thenReturn(new LayoutRenderer.Rendered("image/png", new byte[] {1, 2, 3}));
    }

    @Test
    void createNeedsAnAssetOfTheSameClient() {
        when(assets.findByIdAndClientRef("a1", OTHER)).thenReturn(Optional.empty());
        assertEquals(404, assertThrows(OrderException.class, () -> service.create(OTHER, "a1", "t1")).status());
        verify(resources, never()).save(any());
    }

    @Test
    void createStartsInDraft() {
        ClientAsset a = new ClientAsset();
        a.setId("a1");
        when(assets.findByIdAndClientRef("a1", ME)).thenReturn(Optional.of(a));
        ClientResource r = service.create(ME, "a1", "t1");
        assertEquals(ClientResource.DRAFT, r.getStatus());
        assertEquals(ME, r.getClientRef());
    }

    @Test
    void digitalOnlyTemplateCannotBeCreated() {
        template.setDigitalOnly(true);
        ClientAsset a = new ClientAsset();
        a.setId("a1");
        when(assets.findByIdAndClientRef("a1", ME)).thenReturn(Optional.of(a));
        assertEquals(400, assertThrows(OrderException.class, () -> service.create(ME, "a1", "t1")).status());
    }

    @Test
    void otherClientSeesNothing() {
        assertEquals(404, assertThrows(OrderException.class, () -> service.get(OTHER, "r1")).status());
        assertEquals(404, assertThrows(OrderException.class, () -> service.setOptions(OTHER, "r1", Map.of())).status());
        assertEquals(404, assertThrows(OrderException.class, () -> service.approveProof(OTHER, "r1")).status());
        assertEquals(404, assertThrows(OrderException.class, () -> service.quote(OTHER, "r1", 1, "US")).status());
        assertEquals(404, assertThrows(OrderException.class, () -> service.order(OTHER, "r1", "q", "ad", "k")).status());
        verify(layout, never()).render(any());
    }

    @Test
    void optionsAreValidatedAgainstTheTemplate() {
        Map<String, Object> ok = new HashMap<>();
        ok.put("size", "std");
        ok.put("stock", "matte");
        ok.put("quantity", 100);
        ClientResource r = service.setOptions(ME, "r1", ok);
        assertEquals(ClientResource.DRAFT, r.getStatus());
        assertEquals(100, service.optionsOf(r).get("quantity"));

        assertEquals(400, assertThrows(OrderException.class, () -> service.setOptions(ME, "r1", Map.of("size", "huge"))).status());
        assertEquals(400, assertThrows(OrderException.class, () -> service.setOptions(ME, "r1", Map.of("quantity", 0))).status());
        assertEquals(400, assertThrows(OrderException.class, () -> service.setOptions(ME, "r1", Map.of("partnerSku", "x"))).status());
    }

    @Test
    void proofThenApproveThenOrder() {
        assertEquals(409, assertThrows(OrderException.class, () -> service.approveProof(ME, "r1")).status());

        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        assertEquals(ClientResource.PROOF_READY, resource.getStatus());

        service.approveProof(ME, "r1");
        assertEquals(ClientResource.APPROVED, resource.getStatus());
        assertNotNull(resource.getProofApprovedAt());

        Quote q = new Quote("q1", Instant.now().plus(30, ChronoUnit.MINUTES),
            List.of(new QuoteLine("r1", 50, BigDecimal.ONE, BigDecimal.TEN)), BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.TEN, "USD");
        when(pricing.findQuote("q1")).thenReturn(Optional.of(q));
        PrintOrder placed = new PrintOrder();
        placed.setId("o1");
        when(orders.place(ME, "q1", true, "key-1", "ad1")).thenReturn(placed);
        assertEquals("o1", service.order(ME, "r1", "q1", "ad1", "key-1").getId());
    }

    @Test
    void lookingAtThePreviewKeepsTheDraft() {
        assertNotNull(service.preview(ME, "r1").bytes());
        assertEquals(ClientResource.DRAFT, resource.getStatus());
    }

    @Test
    void changingTheMaterialWithdrawsTheApproval() {
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        service.approveProof(ME, "r1");
        service.setOptions(ME, "r1", Map.of("stock", "matte"));
        assertEquals(ClientResource.DRAFT, resource.getStatus());
        assertNull(resource.getProofApprovedAt());
    }

    private void withDecorations() {
        template.setPrintSpecJson(ai.genesisbrands.fulfilment.render.DecorationsTest.HAT);
    }

    @Test
    void anOfferedDecorationIsAcceptedAndAnUnknownOneRefused() {
        withDecorations();
        assertEquals("dtf", ResourceService.validateOptions(template, Map.of("decoration", "dtf")).get("decoration"));
        assertNull(ResourceService.validateOptions(template, Map.of("decoration", " ")).get("decoration"));
        assertEquals(400, assertThrows(OrderException.class,
            () -> ResourceService.validateOptions(template, Map.of("decoration", "laser"))).status());
        template.setPrintSpecJson(null);
        assertEquals(400, assertThrows(OrderException.class,
            () -> ResourceService.validateOptions(template, Map.of("decoration", "dtf"))).status());
    }

    @Test
    void aDecorationWithOtherLimitsNeedsTheDesignMadeAgain() {
        withDecorations();
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        service.approveProof(ME, "r1");
        assertEquals(409, assertThrows(OrderException.class,
            () -> service.setOptions(ME, "r1", Map.of("decoration", "dtf"))).status());
        assertEquals(ClientResource.APPROVED, resource.getStatus());
        // after the redesign (ProductDrafts.redecorate) it is set, and the approval is withdrawn
        service.setOptions(ME, "r1", Map.of("decoration", "dtf"), true);
        assertEquals("dtf", service.optionsOf(resource).get("decoration"));
        assertEquals(ClientResource.DRAFT, resource.getStatus());
        assertNull(resource.getProofApprovedAt());
    }

    @Test
    void optionsWithoutADecorationKeepTheOneChosen() {
        withDecorations();
        service.setOptions(ME, "r1", Map.of("decoration", "dtf"), true);
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        service.approveProof(ME, "r1");
        service.setOptions(ME, "r1", Map.of("size", "std", "quantity", 50));
        assertEquals("dtf", service.optionsOf(resource).get("decoration"));
        assertEquals(ClientResource.APPROVED, resource.getStatus());
    }

    @Test
    void choosingTheDefaultDecorationExplicitlyKeepsTheApproval() {
        withDecorations();
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        service.approveProof(ME, "r1");
        service.setOptions(ME, "r1", Map.of("decoration", "embroidery"));
        assertEquals(ClientResource.APPROVED, resource.getStatus());
    }

    @Test
    void decorationRules() {
        withDecorations();
        assertEquals(true, ResourceService.needsRedesign(template, Map.of(), Map.of("decoration", "dtf")));
        assertEquals(false, ResourceService.needsRedesign(template, Map.of(), Map.of("decoration", "embroidery")));
        assertEquals("embroidery", ResourceService.withDefaultDecoration(template, Map.of()).get("decoration"));
        assertEquals(false, ResourceService.sameProduct(Map.of("decoration", "embroidery"), Map.of("decoration", "dtf")));
        template.setPrintSpecJson(null);
        assertEquals(false, ResourceService.needsRedesign(template, Map.of(), Map.of("decoration", "dtf")));
        assertNull(ResourceService.withDefaultDecoration(template, Map.of()).get("decoration"));
    }

    @Test
    void sizeAndQuantityAtOrderKeepTheApproval() {
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        service.approveProof(ME, "r1");
        service.setOptions(ME, "r1", Map.of("size", "std", "quantity", 100, "rush", true));
        assertEquals(ClientResource.APPROVED, resource.getStatus());
        org.junit.jupiter.api.Assertions.assertNotNull(resource.getProofApprovedAt());
        assertEquals(100, service.optionsOf(resource).get("quantity"));
    }

    private void withColours() {
        template.setOptionsSchemaJson("{\"sizes\":[{\"key\":\"std\"}],\"stocks\":[{\"key\":\"matte\"}],"
            + "\"colours\":[{\"key\":\"navy\"},{\"key\":\"white\"},{\"key\":\"black\"}],\"quantityTiers\":[50,100]}");
    }

    @Test
    void buyerColoursAreValidatedAndTheDefaultMustBeOne() {
        withColours();
        service.setOptions(ME, "r1", Map.of("colour", "navy", "colours", List.of("navy", "white", "navy")));
        assertEquals(List.of("navy", "white"), service.optionsOf(resource).get("colours"));

        assertEquals(400, assertThrows(OrderException.class,
            () -> service.setOptions(ME, "r1", Map.of("colours", List.of("navy", "pink")))).status());
        assertEquals(400, assertThrows(OrderException.class,
            () -> service.setOptions(ME, "r1", Map.of("colour", "black", "colours", List.of("navy", "white")))).status());

        service.setOptions(ME, "r1", Map.of("colour", "white", "colours", List.of("white")));
        assertNull(service.optionsOf(resource).get("colours"), "one colour means a fixed product");
    }

    @Test
    void buyerColoursWithoutADefaultTakeTheFirst() {
        withColours();
        service.setOptions(ME, "r1", Map.of("colours", List.of("white", "black")));
        assertEquals("white", service.optionsOf(resource).get("colour"));
    }

    @Test
    void choosingAnOfferedColourAtOrderKeepsTheApproval() {
        withColours();
        service.setOptions(ME, "r1", Map.of("colour", "navy", "colours", List.of("navy", "white")));
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        service.approveProof(ME, "r1");
        service.setOptions(ME, "r1", Map.of("colour", "white", "colours", List.of("navy", "white"), "quantity", 50));
        assertEquals(ClientResource.APPROVED, resource.getStatus());
    }

    @Test
    void changingTheColourModeWithdrawsTheApproval() {
        withColours();
        service.setOptions(ME, "r1", Map.of("colour", "navy"));
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        service.approveProof(ME, "r1");
        service.setOptions(ME, "r1", Map.of("colour", "navy", "colours", List.of("navy", "white")));
        assertEquals(ClientResource.DRAFT, resource.getStatus());
    }

    @Test
    void sameProductRules() {
        assertEquals(true, ResourceService.sameProduct(Map.of("colour", "navy"), Map.of("colour", "navy", "size", "l")));
        assertEquals(false, ResourceService.sameProduct(Map.of("colour", "navy"), Map.of("colour", "white")));
        assertEquals(true, ResourceService.sameProduct(
            Map.of("colour", "navy", "colours", List.of("navy", "white")),
            Map.of("colour", "white", "colours", List.of("white", "navy"))));
        assertEquals(false, ResourceService.sameProduct(
            Map.of("colour", "navy", "colours", List.of("navy", "white")),
            Map.of("colour", "navy", "colours", List.of("navy", "white", "black"))));
        assertEquals(false, ResourceService.sameProduct(Map.of("stock", "matte"), Map.of("stock", "gloss")));
    }

    @Test
    void orderIsRefusedBeforeApprovalAndForAForeignQuote() {
        service.proof(ME, "r1", LayoutRenderer.Format.PNG);
        Quote q = new Quote("q1", Instant.now().plus(30, ChronoUnit.MINUTES),
            List.of(new QuoteLine("r1", 1, BigDecimal.ONE, BigDecimal.ONE)), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, "USD");
        when(pricing.findQuote("q1")).thenReturn(Optional.of(q));
        assertEquals(409, assertThrows(OrderException.class, () -> service.order(ME, "r1", "q1", "ad", "k")).status());

        Quote other = new Quote("q2", Instant.now().plus(30, ChronoUnit.MINUTES),
            List.of(new QuoteLine("zzz", 1, BigDecimal.ONE, BigDecimal.ONE)), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ONE, "USD");
        when(pricing.findQuote("q2")).thenReturn(Optional.of(other));
        assertEquals(400, assertThrows(OrderException.class, () -> service.order(ME, "r1", "q2", "ad", "k")).status());
        verify(orders, never()).place(anyString(), anyString(), org.mockito.ArgumentMatchers.anyBoolean(), anyString(), anyString());
    }

    @Test
    void orderedResourceIsLocked() {
        resource.setStatus(ClientResource.ORDERED);
        assertEquals(409, assertThrows(OrderException.class, () -> service.setOptions(ME, "r1", Map.of())).status());
    }

    @Test
    void missingRendererAnswers503() {
        when(renderer.getIfAvailable()).thenReturn(null);
        assertEquals(503, assertThrows(OrderException.class, () -> service.proof(ME, "r1", LayoutRenderer.Format.PNG)).status());
        assertEquals(ClientResource.DRAFT, resource.getStatus());
    }

    @Test
    void quoteUsesTheOptionQuantity() {
        resource.setOptionsJson("{\"quantity\":50}");
        service.quote(ME, "r1", null, "gb");
        verify(pricing).quote(eq(resource), eq(50), eq("GB"));
        verify(pricing, never()).quote(any(), eq(1), anyString());
    }

    @Test
    void theLogoColourIsCheckedAndChangingItNeedsANewApproval() {
        template.setOptionsSchemaJson("{\"colours\":[{\"key\":\"black\",\"label\":\"Black\"},{\"key\":\"white\",\"label\":\"White\"}]}");
        Map<String, Object> ok = ResourceService.validateOptions(template,
            Map.of("logoTone", Map.of("all", "dark", "colours", Map.of("black", "light"))));
        assertEquals(Map.of("all", "dark", "colours", Map.of("black", "light")), ok.get("logoTone"));
        // Auto with no single-colour changes is the default, so nothing is stored.
        assertNull(ResourceService.validateOptions(template, Map.of("logoTone", Map.of("all", "auto"))).get("logoTone"));
        assertEquals(400, assertThrows(OrderException.class, () -> ResourceService.validateOptions(template,
            Map.of("logoTone", Map.of("all", "neon")))).status());
        assertEquals(400, assertThrows(OrderException.class, () -> ResourceService.validateOptions(template,
            Map.of("logoTone", Map.of("colours", Map.of("pink", "dark"))))).status());
        assertEquals(400, assertThrows(OrderException.class, () -> ResourceService.validateOptions(template,
            Map.of("logoTone", "dark"))).status());
        assertEquals(false, ResourceService.sameProduct(Map.of(), Map.of("logoTone", Map.of("all", "light"))));
        assertEquals(true, ResourceService.sameProduct(Map.of("logoTone", Map.of("all", "light", "colours", Map.of())),
            Map.of("logoTone", Map.of("all", "light"))));
    }
}
