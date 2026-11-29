package ai.genesisbrands.fulfilment.consultant;

import ai.genesisbrands.fulfilment.ChatProofApproval;
import ai.genesisbrands.fulfilment.ChatProofApprovalRepository;
import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.connect.FulfilmentClientApi;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.service.AgentCatalogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FulfilmentConsultantToolsTest {

    static final String ME = "client-1";

    ResourceService resources = mock(ResourceService.class);
    PrintOrderService orders = mock(PrintOrderService.class);
    FulfilmentClientApi api = mock(FulfilmentClientApi.class);
    ChatProofApprovalRepository approvals = mock(ChatProofApprovalRepository.class);
    AgentCatalogService catalog = mock(AgentCatalogService.class);
    PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    FulfilmentConsultantTools tools;
    ClientResource resource;
    Instant approvedAt = Instant.parse("2026-11-29T09:00:00Z");

    @BeforeEach
    void setUp() {
        tools = new FulfilmentConsultantTools(resources, orders, api, approvals, catalog, templates);
        resource = new ClientResource();
        resource.setId("r1");
        resource.setClientRef(ME);
        resource.setStatus(ClientResource.APPROVED);
        resource.setProofApprovedAt(approvedAt);
        when(resources.get(ME, "r1")).thenReturn(resource);
    }

    @Test
    void noClientMeansNoTools() {
        assertTrue(tools.toolsFor("engagement:e1", null).isEmpty());
        assertTrue(tools.toolsFor("engagement:e1", " ").isEmpty());
        assertTrue(tools.toolsFor("engagement:e1").isEmpty());
    }

    @Test
    void rosterHasTheOrderingTools() {
        var names = tools.toolsFor("engagement:e1", ME).stream().map(t -> t.getToolDefinition().name()).toList();
        assertTrue(names.containsAll(List.of("list_templates", "make_resource", "quote_resource", "approve_proof", "place_order")));
    }

    @Test
    void placeOrderRefusesWithoutAChatApproval() {
        when(approvals.existsByClientRefAndResourceIdAndProofApprovedAt(ME, "r1", approvedAt)).thenReturn(false);
        var in = new FulfilmentConsultantTools.PlaceInput("r1", "q1", "a1", "idem");
        assertEquals(409, assertThrows(OrderException.class, () -> tools.place(ME, in)).status());
        verify(resources, never()).order(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void placeOrderRefusesWhenProofNotApproved() {
        resource.setStatus(ClientResource.PROOF_READY);
        var in = new FulfilmentConsultantTools.PlaceInput("r1", "q1", "a1", "idem");
        assertEquals(409, assertThrows(OrderException.class, () -> tools.place(ME, in)).status());
    }

    @Test
    void placeOrderNeedsQuoteAddressAndIdempotencyKey() {
        for (var in : List.of(new FulfilmentConsultantTools.PlaceInput("r1", null, "a1", "i"),
            new FulfilmentConsultantTools.PlaceInput("r1", "q1", "", "i"),
            new FulfilmentConsultantTools.PlaceInput("r1", "q1", "a1", null))) {
            assertEquals(400, assertThrows(OrderException.class, () -> tools.place(ME, in)).status());
        }
    }

    @Test
    void placeOrderWorksAfterTheApprovalIsRecorded() {
        when(approvals.existsByClientRefAndResourceIdAndProofApprovedAt(ME, "r1", approvedAt)).thenReturn(true);
        PrintOrder o = new PrintOrder();
        when(resources.order(ME, "r1", "q1", "a1", "idem")).thenReturn(o);
        tools.place(ME, new FulfilmentConsultantTools.PlaceInput("r1", "q1", "a1", "idem"));
        verify(resources).order(ME, "r1", "q1", "a1", "idem");
    }

    @Test
    void approveNeedsTheClientsOwnWordsAndRecordsIt() {
        var blank = new FulfilmentConsultantTools.ApproveInput("r1", " ");
        assertEquals(400, assertThrows(OrderException.class, () -> tools.approve(ME, blank)).status());
        verify(resources, never()).approveProof(anyString(), anyString());

        when(resources.approveProof(ME, "r1")).thenReturn(resource);
        tools.approve(ME, new FulfilmentConsultantTools.ApproveInput("r1", "Yes, looks great"));
        verify(approvals).save(any(ChatProofApproval.class));
    }

    @Test
    void toolsActOnlyForTheClientTheyWereBuiltFor() {
        // A resource id belonging to another client is never found: every call carries ME.
        when(resources.get("client-2", "r1")).thenThrow(OrderException.notFound("Resource not found."));
        var in = new FulfilmentConsultantTools.PlaceInput("r1", "q1", "a1", "idem");
        assertEquals(404, assertThrows(OrderException.class, () -> tools.place("client-2", in)).status());
        verify(resources, never()).order(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void makeResourceChecksTheProducingAgentIsReachable() {
        PrintTemplate t = new PrintTemplate();
        t.setId("t1");
        t.setActive(true);
        t.setProducedBy("flyer");
        when(templates.findById("t1")).thenReturn(Optional.of(t));
        org.mockito.Mockito.doThrow(new org.springframework.web.server.ResponseStatusException(
            org.springframework.http.HttpStatus.NOT_FOUND)).when(catalog).requireAvailableForCustomerTools("flyer");
        var make = tools.toolsFor("engagement:e1", ME).stream()
            .filter(c -> c.getToolDefinition().name().equals("make_resource")).findFirst().orElseThrow();
        String out = make.call("{\"assetId\":\"a1\",\"templateId\":\"t1\"}");
        assertTrue(out.contains("error"));
        verify(resources, never()).create(anyString(), anyString(), anyString());
    }
}
