package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.ClientResourceRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductUsageRepository;
import ai.genesisbrands.fulfilment.generation.AssetGenerationService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class ProductDraftsTest {

    private final ResourceService resources = mock(ResourceService.class);
    private final ClientResourceRepository rows = mock(ClientResourceRepository.class);
    private final ClientAssetRepository assets = mock(ClientAssetRepository.class);
    private final PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    private final ProductUsageRepository usages = mock(ProductUsageRepository.class);
    private final ProductService products = mock(ProductService.class);
    private final AssetGenerationService generation = mock(AssetGenerationService.class);
    private final AgentCatalogService catalog = mock(AgentCatalogService.class);
    private final Map<String, ClientAsset> stored = new HashMap<>();
    private ProductDrafts drafts;
    private PrintTemplate tee;

    @BeforeEach
    void setUp() {
        ObjectProvider<AssetGenerationService> gen = mock(ObjectProvider.class);
        when(gen.getIfAvailable()).thenReturn(generation);
        ObjectProvider<AgentCatalogService> cat = mock(ObjectProvider.class);
        when(cat.getIfAvailable()).thenReturn(catalog);
        drafts = new ProductDrafts(resources, rows, assets, templates, usages, products, gen, cat, null);

        tee = new PrintTemplate();
        tee.setId("t-tee");
        tee.setName("T-shirt");
        tee.setAssetKind("TSHIRT");
        tee.setProducedBy("merch-graphics");
        tee.setActive(true);
        tee.setPrintSpecJson("{\"trim\":{\"w\":300,\"h\":400,\"unit\":\"mm\"}}");
        when(templates.findById("t-tee")).thenReturn(Optional.of(tee));
        when(generation.canDesign(tee)).thenReturn(true);
        when(catalog.isAvailableForCustomerTools("merch-graphics")).thenReturn(true);
        when(assets.findByIdAndClientRef(anyString(), eq("c1"))).thenAnswer(inv -> Optional.ofNullable(stored.get(inv.<String>getArgument(0))));
        when(assets.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(products.get(eq("c1"), anyString())).thenReturn(null);
    }

    private ClientAsset asset(String id, String stage) {
        ClientAsset a = new ClientAsset();
        a.setId(id);
        a.setClientRef("c1");
        a.setTemplateId("t-tee");
        a.setProducedBy("merch-graphics");
        a.setStage(stage);
        stored.put(id, a);
        return a;
    }

    private ClientResource resource(String id, String status, String assetId) {
        ClientResource r = new ClientResource();
        r.setId(id);
        r.setClientRef("c1");
        r.setTemplateId("t-tee");
        r.setStatus(status);
        r.setAssetId(assetId);
        when(resources.get("c1", id)).thenReturn(r);
        when(resources.templateOf(r)).thenReturn(tee);
        return r;
    }

    private void designs(String assetId) {
        when(generation.designForTemplate(eq(tee), eq("c1"), any(), any(), any(), any())).thenAnswer(inv -> {
            asset(assetId, ClientAsset.STAGE_READY);
            return new AssetGenerationService.AssetResult(assetId, "merch-graphics", "TSHIRT", "T-shirt", Map.of(), "",
                null, null, null, List.of(), List.of());
        });
    }

    @Test
    void createDesignsWithTheInstructionsAfterCheckingTheAllowance() {
        designs("a1");
        ClientResource r = resource("r1", ClientResource.DRAFT, null);
        when(resources.createFromTemplate("c1", "t-tee")).thenReturn(r);
        when(resources.replaceArtwork("c1", "r1", "a1")).thenReturn(r);

        drafts.create("c1", "t-tee", "Black", "  Small logo on the left chest  ");

        InOrder order = inOrder(resources, generation);
        order.verify(resources).requireDesignRound("c1");
        order.verify(generation).designForTemplate(eq(tee), eq("c1"), eq("Small logo on the left chest"), isNull(), isNull(), any());
        order.verify(resources).createFromTemplate("c1", "t-tee");
        verify(resources).replaceArtwork("c1", "r1", "a1");
        verify(resources).setOptions("c1", "r1", Map.of("colour", "Black"), true);
        // the brief is kept for every later round of changes
        assertEquals("Small logo on the left chest", r.getInstructions());
        verify(rows).save(r);
        assertEquals(ClientAsset.STAGE_DRAFT, stored.get("a1").getStage());
    }

    @Test
    void aRefreshIsANewDraftFromTheCurrentBrandAndLeavesTheOldProductAlone() {
        designs("a2");
        ClientResource old = resource("r-old", ClientResource.ORDERED, "a-old");
        Map<String, Object> content = Map.of("headline", "Hello");
        when(resources.contentOf("c1", old)).thenReturn(content);
        when(products.get("c1", "r-old")).thenReturn(new ProductService.Product("r-old", "Logo tee", "t-tee", "T-shirt",
            "apparel", "ORDERED", "ORDERED", "a-old", List.of("front"), List.of(), null, List.of(), Map.of("colour", "Navy"), 0,
            List.of(), true, null, java.time.Instant.now(), java.time.Instant.now()));
        ClientResource fresh = resource("r-new", ClientResource.DRAFT, null);
        when(resources.createFromTemplate("c1", "t-tee")).thenReturn(fresh);
        when(resources.replaceArtwork("c1", "r-new", "a2")).thenReturn(fresh);

        drafts.refresh("c1", "r-old");

        InOrder order = inOrder(resources, generation);
        order.verify(resources).requireDesignRound("c1");
        order.verify(generation).designForTemplate(eq(tee), eq("c1"), isNull(), eq(ProductDrafts.REFRESH_FEEDBACK), eq(content), any());
        verify(resources).setOptions("c1", "r-new", Map.of("colour", "Navy"), true);
        verify(resources, never()).replaceArtwork(eq("c1"), eq("r-old"), anyString());
        assertEquals(ClientAsset.STAGE_DRAFT, stored.get("a2").getStage());
    }

    private void hat() {
        tee.setPrintSpecJson(ai.genesisbrands.fulfilment.render.DecorationsTest.HAT);
        when(generation.canDesign(any())).thenReturn(true);
        when(generation.designForTemplate(any(), eq("c1"), any(), any(), any(), any())).thenAnswer(inv -> {
            asset("a2", ClientAsset.STAGE_READY);
            return new AssetGenerationService.AssetResult("a2", "merch-graphics", "TSHIRT", "Hat", Map.of(), "",
                null, null, null, List.of(), List.of());
        });
    }

    @Test
    void createDesignsForTheChosenDecorationsLimits() {
        hat();
        ClientResource r = resource("r1", ClientResource.DRAFT, null);
        when(resources.createFromTemplate("c1", "t-tee")).thenReturn(r);
        when(resources.replaceArtwork("c1", "r1", "a2")).thenReturn(r);

        drafts.create("c1", "t-tee", null, null, null, "dtf", null, null);

        verify(generation).designForTemplate(org.mockito.ArgumentMatchers.argThat(t ->
            ai.genesisbrands.fulfilment.render.Decoration.of(t.getPrintSpecJson()).method().equals("print")), eq("c1"), any(), any(), any(), any());
        verify(resources).setOptions("c1", "r1", Map.of("decoration", "dtf"), true);
        assertThrows(OrderException.class, () -> drafts.create("c1", "t-tee", null, null, null, "laser", null, null));
    }

    @Test
    void aDecorationWithOtherLimitsMakesTheDesignAgainWithoutUsingADesign() {
        hat();
        asset("a1", ClientAsset.STAGE_DRAFT);
        ClientResource r = resource("r1", ClientResource.APPROVED, "a1");
        when(resources.optionsOf(r)).thenReturn(Map.of("colour", "black"));
        when(resources.contentOf("c1", r)).thenReturn(Map.of("headline", "Hi"));
        ClientResource now = new ClientResource();
        now.setId("r1");
        now.setAssetId("a2");
        now.setChangesUsed(2);
        when(resources.replaceArtwork("c1", "r1", "a2")).thenReturn(now);

        drafts.redecorate("c1", "r1", "dtf");

        verify(generation).designForTemplate(org.mockito.ArgumentMatchers.argThat(t ->
                ai.genesisbrands.fulfilment.render.Decoration.of(t.getPrintSpecJson()).method().equals("print")),
            eq("c1"), isNull(), org.mockito.ArgumentMatchers.contains("Printed transfer (DTF)"), eq(Map.of("headline", "Hi")), any());
        verify(resources, never()).requireDesignRound(any());
        verify(resources, never()).useDesignRound(any());
        assertEquals(0, now.getChangesUsed());
        verify(resources).setOptions("c1", "r1", Map.of("colour", "black", "decoration", "dtf"), true);
    }

    @Test
    void theSameDecorationOrAnUnknownOneChangesNothing() {
        hat();
        ClientResource r = resource("r1", ClientResource.APPROVED, "a1");
        when(resources.optionsOf(r)).thenReturn(Map.of());
        drafts.redecorate("c1", "r1", "embroidery");
        assertThrows(OrderException.class, () -> drafts.redecorate("c1", "r1", "laser"));
        resource("r2", ClientResource.ORDERED, "a1");
        assertThrows(OrderException.class, () -> drafts.redecorate("c1", "r2", "dtf"));
        verify(generation, never()).designForTemplate(any(), any(), any(), any(), any(), any());
        verify(resources, never()).setOptions(any(), any(), any(), org.mockito.ArgumentMatchers.anyBoolean());
    }

    @Test
    void aRetiredProductIsNotRefreshed() {
        ClientResource old = resource("r-old", ClientResource.ORDERED, "a-old");
        old.setRetiredAt(java.time.Instant.now());
        assertThrows(OrderException.class, () -> drafts.refresh("c1", "r-old"));
        verify(resources, never()).requireDesignRound(any());
    }

    @Test
    void noDesignWhenTheAllowanceIsSpent() {
        doThrow(new OrderException(429, "used")).when(resources).requireDesignRound("c1");
        OrderException e = assertThrows(OrderException.class, () -> drafts.create("c1", "t-tee", null, "x"));
        assertEquals(429, e.status());
        verify(generation, never()).designForTemplate(any(), any(), any(), any(), any(), any());
        verify(resources, never()).createFromTemplate(any(), any());
    }

    @Test
    void aTemplateWhoseAgentIsHiddenIsLaidOutFromTheBrand() {
        when(catalog.isAvailableForCustomerTools("merch-graphics")).thenReturn(false);
        ClientResource r = resource("r1", ClientResource.DRAFT, null);
        when(resources.createFromTemplate("c1", "t-tee")).thenReturn(r);

        drafts.create("c1", "t-tee", null, "ignored");

        verify(generation, never()).designForTemplate(any(), any(), any(), any(), any(), any());
        verify(resources, never()).replaceArtwork(any(), any(), any());
    }

    @Test
    void changesReviseTheCurrentDesignAndKeepTheOldRound() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        designs("a2");
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        Map<String, Object> before = Map.of("headline", "Baked by the tide");
        when(resources.contentOf("c1", r)).thenReturn(before);
        when(resources.list("c1")).thenReturn(List.of());

        ClientResource after = new ClientResource();
        after.setId("r1");
        after.setStatus(ClientResource.DRAFT);
        after.setAssetId("a2");
        when(resources.replaceArtwork("c1", "r1", "a2")).thenReturn(after);

        drafts.change("c1", "r1", "make the tagline bigger");

        verify(generation).designForTemplate(eq(tee), eq("c1"), isNull(), eq("make the tagline bigger"), eq(before), any());
        // The first rounds of changes are included in the design: no design used.
        verify(resources, never()).requireDesignRound(any());
        verify(resources, never()).useDesignRound(any());
        assertEquals(1, after.getChangesUsed());
        verify(resources).replaceArtwork("c1", "r1", "a2");
        // The earlier round is kept (not archived) so the client can go back to it.
        assertEquals(ClientAsset.STAGE_DRAFT, stored.get("a1").getStage());
        assertTrue(after.getRoundsJson().contains("a1"));
    }

    @Test
    void anAdminRemakeCostsTheClientNothingAndKeepsTheOldRound() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        designs("a2");
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        r.setChangesUsed(1);
        when(rows.findById("r1")).thenReturn(java.util.Optional.of(r));
        when(resources.contentOf("c1", r)).thenReturn(Map.of());
        when(resources.list("c1")).thenReturn(List.of());
        ClientResource after = new ClientResource();
        after.setId("r1");
        after.setStatus(ClientResource.DRAFT);
        after.setAssetId("a2");
        after.setChangesUsed(1);
        when(resources.replaceArtwork("c1", "r1", "a2")).thenReturn(after);

        drafts.remake("r1", "Use the ONE|WAY wordmark.");

        verify(generation).designForTemplate(eq(tee), eq("c1"), isNull(),
            eq(ProductDrafts.REMAKE_FEEDBACK + " Use the ONE|WAY wordmark."), any(), any());
        verify(resources, never()).requireDesignRound(any());
        verify(resources, never()).useDesignRound(any());
        assertEquals(1, after.getChangesUsed());
        assertTrue(after.getRoundsJson().contains("a1"));
    }

    @Test
    void aChangeIsDesignedWithTheBriefTheProductWasMadeWith() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        designs("a2");
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        r.setInstructions("A label for our Brazil, Cerrado Mineiro");
        Map<String, Object> before = Map.of("headline", "Brazil", "subhead", "Cerrado Mineiro");
        when(resources.contentOf("c1", r)).thenReturn(before);
        when(resources.list("c1")).thenReturn(List.of());
        ClientResource after = new ClientResource();
        after.setId("r1");
        after.setStatus(ClientResource.DRAFT);
        after.setAssetId("a2");
        when(resources.replaceArtwork("c1", "r1", "a2")).thenReturn(after);

        drafts.change("c1", "r1", "add the coffee's flavour notes");

        verify(generation).designForTemplate(eq(tee), eq("c1"), eq("A label for our Brazil, Cerrado Mineiro"),
            eq("add the coffee's flavour notes"), eq(before), any());
    }

    @Test
    void aRoundPastTheIncludedChangesUsesADesignAndStartsAFreshSet() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        designs("a2");
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        r.setChangesUsed(ProductDrafts.CHANGES_INCLUDED);
        when(resources.contentOf("c1", r)).thenReturn(Map.of());
        when(resources.list("c1")).thenReturn(List.of());
        ClientResource after = new ClientResource();
        after.setId("r1");
        after.setStatus(ClientResource.DRAFT);
        after.setAssetId("a2");
        after.setChangesUsed(ProductDrafts.CHANGES_INCLUDED);
        when(resources.replaceArtwork("c1", "r1", "a2")).thenReturn(after);

        drafts.change("c1", "r1", "darker blue");

        InOrder order = inOrder(resources, generation);
        order.verify(resources).requireDesignRound("c1");
        order.verify(generation).designForTemplate(any(), any(), any(), any(), any(), any());
        order.verify(resources).useDesignRound("c1");
        assertEquals(0, after.getChangesUsed());
    }

    private void designsWithout(String assetId, String changeMade, List<String> leftOut) {
        when(generation.designForTemplate(eq(tee), eq("c1"), any(), any(), any(), any())).thenAnswer(inv -> {
            asset(assetId, ClientAsset.STAGE_READY);
            return new AssetGenerationService.AssetResult(assetId, "packaging", "product-label", "Label", Map.of(), "",
                null, null, null, List.of(), List.of(), leftOut, changeMade);
        });
    }

    private ClientResource changedTo(String assetId, int used) {
        ClientResource after = new ClientResource();
        after.setId("r1");
        after.setStatus(ClientResource.DRAFT);
        after.setAssetId(assetId);
        after.setChangesUsed(used);
        when(resources.replaceArtwork("c1", "r1", assetId)).thenReturn(after);
        return after;
    }

    @Test
    void aChangeThatCouldMakeNoneOfWhatWasAskedIsNotCountedAndSaysWhatItNeeds() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        designsWithout("a2", "none", List.of("flavour notes"));
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        r.setChangesUsed(1);
        when(resources.contentOf("c1", r)).thenReturn(Map.of());
        when(resources.list("c1")).thenReturn(List.of());
        ClientResource after = changedTo("a2", 1);

        drafts.change("c1", "r1", "add the coffee's flavour notes");

        assertEquals(1, after.getChangesUsed());
        assertEquals("[\"flavour notes\"]", stored.get("a2").getLeftOutJson());
        assertEquals("none", stored.get("a2").getChangeMade());
    }

    @Test
    void aPaidRoundThatCouldMakeNoneOfTheChangeUsesNoDesign() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        designsWithout("a2", "none", List.of("the price"));
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        r.setChangesUsed(ProductDrafts.CHANGES_INCLUDED);
        when(resources.contentOf("c1", r)).thenReturn(Map.of());
        when(resources.list("c1")).thenReturn(List.of());
        ClientResource after = changedTo("a2", ProductDrafts.CHANGES_INCLUDED);

        drafts.change("c1", "r1", "add the price");

        verify(resources).requireDesignRound("c1");
        verify(resources, never()).useDesignRound(any());
        assertEquals(ProductDrafts.CHANGES_INCLUDED, after.getChangesUsed());
    }

    @Test
    void aPartlyMadeChangeIsCountedAndStillNamesWhatWasLeftOut() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        designsWithout("a2", "some", List.of("flavour notes"));
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        when(resources.contentOf("c1", r)).thenReturn(Map.of());
        when(resources.list("c1")).thenReturn(List.of());
        ClientResource after = changedTo("a2", 0);

        drafts.change("c1", "r1", "bigger name and add flavour notes");

        assertEquals(1, after.getChangesUsed());
        assertEquals("some", stored.get("a2").getChangeMade());
        assertEquals("[\"flavour notes\"]", stored.get("a2").getLeftOutJson());
    }

    @Test
    void anAdminGivesBackOneChangeButNeverMoreThanWereUsed() {
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        r.setChangesUsed(2);
        drafts.giveBackChange("c1", "r1");
        assertEquals(1, r.getChangesUsed());
        verify(rows).save(r);
        r.setChangesUsed(0);
        assertEquals(409, assertThrows(OrderException.class, () -> drafts.giveBackChange("c1", "r1")).status());
    }

    @Test
    void aPaidRoundIsRefusedBeforeDesigningWhenTheAllowanceIsSpent() {
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        r.setChangesUsed(ProductDrafts.CHANGES_INCLUDED);
        doThrow(new OrderException(429, "used")).when(resources).requireDesignRound("c1");

        assertEquals(429, assertThrows(OrderException.class, () -> drafts.change("c1", "r1", "darker blue")).status());
        verify(generation, never()).designForTemplate(any(), any(), any(), any(), any(), any());
    }

    @Test
    void goingBackToAnEarlierRoundSwapsItWithTheCurrentOneForFree() {
        ClientResource r = resource("r1", ClientResource.DRAFT, "a2");
        r.setRoundsJson("[\"a1\"]");
        ClientResource after = new ClientResource();
        after.setId("r1");
        after.setStatus(ClientResource.DRAFT);
        after.setAssetId("a1");
        when(resources.replaceArtwork("c1", "r1", "a1")).thenReturn(after);

        drafts.useRound("c1", "r1", "a1");

        verify(resources).replaceArtwork("c1", "r1", "a1");
        verify(resources, never()).useDesignRound(any());
        assertEquals("[\"a2\"]", after.getRoundsJson());
        assertEquals(404, assertThrows(OrderException.class, () -> drafts.useRound("c1", "r1", "zz")).status());
    }

    @Test
    void changesNeedFeedbackAndAnUnorderedProduct() {
        resource("r1", ClientResource.ORDERED, "a1");
        assertEquals(400, assertThrows(OrderException.class, () -> drafts.change("c1", "r1", "  ")).status());
        assertEquals(409, assertThrows(OrderException.class, () -> drafts.change("c1", "r1", "bigger")).status());
        verify(resources, never()).useDesignRound(any());
    }

    @Test
    void approveAndPublishMakesAndApprovesTheProofAndMovesTheArtworkIntoTheKit() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        resource("r1", ClientResource.DRAFT, "a1");

        drafts.accept("c1", "r1");

        InOrder order = inOrder(resources);
        order.verify(resources).proof(eq("c1"), eq("r1"), any());
        order.verify(resources).approveProof("c1", "r1");
        assertEquals(ClientAsset.STAGE_READY, stored.get("a1").getStage());
    }

    @Test
    void onlyADraftCanBeDiscarded() {
        resource("r1", ClientResource.PROOF_READY, "a1");
        assertEquals(409, assertThrows(OrderException.class, () -> drafts.discard("c1", "r1")).status());
        verify(rows, never()).delete(any());
    }

    @Test
    void discardRemovesTheDraftAndArchivesItsArtwork() {
        asset("a1", ClientAsset.STAGE_DRAFT);
        ClientResource r = resource("r1", ClientResource.DRAFT, "a1");
        when(usages.findByResourceId("r1")).thenReturn(List.of());
        when(resources.list("c1")).thenReturn(List.of());

        drafts.discard("c1", "r1");

        verify(rows).delete(r);
        assertEquals(ClientAsset.STAGE_ARCHIVED, stored.get("a1").getStage());
    }

    @Test
    void instructionsAreTrimmedAndCapped() {
        assertNull(ProductDrafts.text("   "));
        assertEquals(ProductDrafts.MAX_TEXT, ProductDrafts.text("x".repeat(5000)).length());
        verify(resources, never()).setOptions(any(), any(), isNull());
    }

    private PrintTemplate book() {
        PrintTemplate b = new PrintTemplate();
        b.setId("t-book");
        b.setName("Hardcover brand book");
        b.setActive(true);
        b.setPrintSpecJson("{\"trim\":{\"w\":210,\"h\":280,\"unit\":\"mm\"},\"accepts\":[\"brand-book\"]}");
        when(templates.findById("t-book")).thenReturn(Optional.of(b));
        return b;
    }

    private ai.genesisbrands.fulfilment.library.LibraryService library() {
        ai.genesisbrands.fulfilment.library.LibraryService lib = mock(ai.genesisbrands.fulfilment.library.LibraryService.class);
        drafts.setLibrary(lib);
        return lib;
    }

    @Test
    void aBookIsMadeFromTheBrandBookFileWithNoDesign() {
        book();
        var lib = library();
        when(lib.printFileOfKind(eq("c1"), eq(List.of("brand-book")))).thenReturn(Optional.of("pf1"));
        ClientResource r = new ClientResource();
        r.setId("r9");
        when(resources.create("c1", "pf1", "t-book")).thenReturn(r);

        drafts.create("c1", "t-book", null, null, "premium", null, null, null);

        verify(resources).create("c1", "pf1", "t-book");
        verify(resources).setOptions("c1", "r9", Map.of("stock", "premium"));
        verify(resources, never()).requireDesignRound(any());
        verify(resources, never()).createFromTemplate(any(), any());
        verify(products).get("c1", "r9");
    }

    @Test
    void aBookWaitsForTheBrandBook() {
        book();
        var lib = library();
        when(lib.printFileOfKind(eq("c1"), any())).thenReturn(Optional.empty());
        OrderException e = assertThrows(OrderException.class,
            () -> drafts.create("c1", "t-book", null, null, null, null, null, null));
        assertTrue(e.getMessage().contains("brand book is not ready"));
        verify(resources, never()).create(any(), any(), any());
    }

    @Test
    void aBookSetupSaysWhatItIsMadeFromAndUsesNoDesign() {
        book();
        when(resources.choicesFor(any())).thenReturn(Map.of());
        ProductDrafts.Setup s = drafts.setup("c1", "t-book");
        assertEquals("brand book", s.madeFrom());
        assertTrue(!s.designable());
        assertNull(s.designsRemaining());
        verify(resources, never()).allowance(any());
    }
}
