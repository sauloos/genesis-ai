package ai.genesisbrands.fulfilment.consultant;

import ai.genesisbrands.fulfilment.DesignAllowance;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.generation.ArtDirection;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.products.ProductDrafts;
import ai.genesisbrands.fulfilment.products.ProductService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import ai.genesisbrands.service.ConsultantActionHandler;
import ai.genesisbrands.service.ConsultantActions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class ProductConsultantToolsTest {

    private final ProductService products = mock(ProductService.class);
    private final ProductDrafts drafts = mock(ProductDrafts.class);
    private final ResourceService resources = mock(ResourceService.class);
    private final PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    private final AgentCatalogService catalog = mock(AgentCatalogService.class);
    private final ConsultantActions actions = mock(ConsultantActions.class);
    private ProductConsultantTools tools;

    @BeforeEach
    void setUp() {
        ObjectProvider<ConsultantActions> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(actions);
        tools = new ProductConsultantTools(products, drafts, resources, templates, catalog, provider);
        PrintTemplate tee = new PrintTemplate();
        tee.setId("t-tee");
        tee.setName("T-shirt");
        tee.setProducedBy("merch-graphics");
        when(templates.findById("t-tee")).thenReturn(Optional.of(tee));
        when(drafts.setup("c1", "t-tee")).thenReturn(new ProductDrafts.Setup("t-tee", "T-shirt", "apparel", null, List.of(),
            List.of(), true, 4L, 5, List.of()));
    }

    private static ProductService.Product product(String id, String status, String workflow) {
        return new ProductService.Product(id, "Logo tee", "t-tee", "T-shirt", "apparel", status, workflow, "a1", List.of("front"),
            List.of(), "/api/client/library/assets/a1/preview", List.of("/api/client/library/assets/a1/mockups/t-tee/p1?v=1"),
            Map.of(), 0, List.of(), false, null, Instant.now(), Instant.now());
    }

    @Test
    void createIsOnlyProposedWithTheCostAndTheClientsWords() {
        when(resources.allowance("c1")).thenReturn(Optional.of(new DesignAllowance.Allowance(4, 5, true)));
        Object reply = tools.proposeCreate("c1", new ProductConsultantTools.CreateInput("t-tee", "Black", " small chest logo ", null));

        ArgumentCaptor<ConsultantActions.Proposal> p = ArgumentCaptor.forClass(ConsultantActions.Proposal.class);
        verify(actions).propose(eq("c1"), p.capture());
        assertEquals("product", p.getValue().type());
        assertEquals("Uses 1 of your 4 designs left this month", p.getValue().cost());
        assertNull(p.getValue().blockedReason());
        assertEquals(Map.of("op", "create", "templateId", "t-tee", "colour", "Black", "instructions", "small chest logo"),
            p.getValue().params());
        verify(drafts, never()).create(any(), any(), any(), any());
        assertTrue(reply.toString().contains("press Confirm"));
    }

    @Test
    void aSpentAllowanceShowsWhyInsteadOfConfirm() {
        when(resources.allowance("c1")).thenReturn(Optional.of(new DesignAllowance.Allowance(0, 5, true)));
        tools.proposeCreate("c1", new ProductConsultantTools.CreateInput("t-tee", null, null, null));
        ArgumentCaptor<ConsultantActions.Proposal> p = ArgumentCaptor.forClass(ConsultantActions.Proposal.class);
        verify(actions).propose(eq("c1"), p.capture());
        assertEquals("You have used all 5 designs for this month. They reset next month.", p.getValue().blockedReason());
    }

    @Test
    void aTemplateWhoseAgentIsNotOfferedIsRefused() {
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND)).when(catalog).requireAvailableForCustomerTools("merch-graphics");
        assertThrows(ResponseStatusException.class,
            () -> tools.proposeCreate("c1", new ProductConsultantTools.CreateInput("t-tee", null, null, null)));
        verify(actions, never()).propose(any(), any());
    }

    @Test
    void aChangeIsIncludedUntilTheDesignsChangesAreUsed() {
        when(resources.allowance("c1")).thenReturn(Optional.of(new DesignAllowance.Allowance(4, 5, true)));
        when(products.get("c1", "r1")).thenReturn(product("r1", "DRAFT", "DRAFT"));
        tools.proposeChange("c1", new ProductConsultantTools.ChangeInput("r1", "bigger"));
        ProductService.Product used = product("r1", "DRAFT", "DRAFT");
        ProductService.Product spent = new ProductService.Product(used.id(), used.name(), used.templateId(), used.templateName(),
            used.category(), used.status(), used.workflowStatus(), used.artworkAssetId(), used.sides(), used.files(), used.previewUrl(),
            used.photos(), used.options(), 0, List.of(), false, null, used.createdAt(), used.updatedAt(), List.of(), 2, 2);
        when(products.get("c1", "r2")).thenReturn(spent);
        tools.proposeChange("c1", new ProductConsultantTools.ChangeInput("r2", "smaller"));

        ArgumentCaptor<ConsultantActions.Proposal> p = ArgumentCaptor.forClass(ConsultantActions.Proposal.class);
        verify(actions, org.mockito.Mockito.times(2)).propose(eq("c1"), p.capture());
        assertEquals("Included (2 of 2 changes left on this design)", p.getAllValues().get(0).cost());
        assertEquals("Uses 1 of your 4 designs left this month", p.getAllValues().get(1).cost());
    }

    @Test
    void changesNeedFeedbackAndAnUnorderedProduct() {
        assertThrows(OrderException.class, () -> tools.proposeChange("c1", new ProductConsultantTools.ChangeInput("r1", " ")));
        when(products.get("c1", "r1")).thenReturn(product("r1", "ORDERED", "ORDERED"));
        assertThrows(OrderException.class, () -> tools.proposeChange("c1", new ProductConsultantTools.ChangeInput("r1", "bigger")));
        verify(actions, never()).propose(any(), any());
    }

    @Test
    void acceptingNeedsTheClientsOwnWords() {
        assertThrows(OrderException.class, () -> tools.accept("c1", new ProductConsultantTools.AcceptInput("r1", "  ")));
        verify(drafts, never()).accept(any(), any());
        when(drafts.accept("c1", "r1")).thenReturn(product("r1", "READY", "PROOF_READY"));
        assertEquals("READY", ((Map<String, Object>) tools.accept("c1", new ProductConsultantTools.AcceptInput("r1", "yes, love it"))).get("status"));
    }

    @Test
    void onlyADraftCanBeProposedForDiscarding() {
        when(products.get("c1", "r1")).thenReturn(product("r1", "READY", "PROOF_READY"));
        assertThrows(OrderException.class, () -> tools.proposeDiscard("c1", new ProductConsultantTools.ProductInput("r1")));
        verify(actions, never()).propose(any(), any());
    }

    @Test
    void confirmingMakesTheDraftAndLinksToItsReview() {
        ProductActionHandler handler = new ProductActionHandler(drafts, templates, catalog, products, resources, "/live/home");
        when(drafts.create(eq("c1"), eq("t-tee"), eq("Black"), eq("small"), any(ArtDirection.class))).thenReturn(product("r1", "DRAFT", "DRAFT"));
        ConsultantActionHandler.Done done = handler.complete("c1",
            Map.of("op", "create", "templateId", "t-tee", "colour", "Black", "instructions", "small"));
        verify(catalog).requireAvailableForCustomerTools("merch-graphics");
        assertEquals("/live/home?open=r1", done.url());
        assertEquals("Review the draft", done.label());
        assertEquals("/api/client/library/assets/a1/mockups/t-tee/p1?v=1", done.imageUrl());
    }

    @Test
    void refusalsAtConfirmTimeBecomeTheCardsMessage() {
        ProductActionHandler handler = new ProductActionHandler(drafts, templates, catalog, products, resources, "/live/home");
        when(drafts.change(eq("c1"), eq("r1"), anyString(), any(ArtDirection.class))).thenThrow(new OrderException(429, "No designs left this month."));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
            () -> handler.complete("c1", Map.of("op", "change", "productId", "r1", "feedback", "bigger")));
        assertEquals(429, e.getStatusCode().value());
        assertEquals("No designs left this month.", e.getReason());
    }

    @Test
    void confirmingALogoColourForOneColourKeepsTheOtherChanges() {
        ProductActionHandler handler = new ProductActionHandler(drafts, templates, catalog, products, resources, "/live/home");
        ProductService.Product p = product("r1", "READY", "PROOF_READY");
        ProductService.Product withTone = new ProductService.Product(p.id(), p.name(), p.templateId(), p.templateName(), p.category(),
            p.status(), p.workflowStatus(), p.artworkAssetId(), p.sides(), p.files(), p.previewUrl(), p.photos(),
            Map.of("colour", "black", "logoTone", Map.of("all", "dark", "colours", Map.of("white", "brand"))),
            0, List.of(), false, null, Instant.now(), Instant.now());
        when(products.get("c1", "r1")).thenReturn(withTone);
        handler.complete("c1", Map.of("op", "logoTone", "productId", "r1", "tone", "light", "colour", "black"));
        ArgumentCaptor<Map<String, Object>> opts = ArgumentCaptor.forClass(Map.class);
        verify(resources).setOptions(eq("c1"), eq("r1"), opts.capture());
        assertEquals(Map.of("all", "dark", "colours", Map.of("white", "brand", "black", "light")), opts.getValue().get("logoTone"));
        assertEquals("black", opts.getValue().get("colour"));

        handler.complete("c1", Map.of("op", "logoTone", "productId", "r1", "tone", "reset", "colour", "white"));
        verify(resources, org.mockito.Mockito.times(2)).setOptions(eq("c1"), eq("r1"), opts.capture());
        assertEquals(Map.of("all", "dark", "colours", Map.of()), opts.getValue().get("logoTone"));
    }
}
