package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorKey;
import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.connector.mcp.McpTool;
import ai.genesisbrands.fulfilment.orders.OrderException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The REST and MCP faces act only for the connector key's own client. */
class ProductDesignConnectorTest {

    /** {@code ConnectorPrincipal.REQUEST_ATTRIBUTE} is package-private; it is the class name. */
    static final String PRINCIPAL = ConnectorPrincipal.class.getName();

    final ConnectorPrincipal alice = new ConnectorPrincipal("key-a", "alice app", ConnectorKey.SCOPE_CLIENT, "alice");
    final ObjectMapper json = new ObjectMapper();
    ConnectorProductDesigns designs;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        designs = mock(ConnectorProductDesigns.class);
        mvc = MockMvcBuilders.standaloneSetup(new ProductDesignConnector.Rest(designs)).build();
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    private RequestPostProcessor as(ConnectorPrincipal p) {
        return r -> {
            r.setAttribute(PRINCIPAL, p);
            return r;
        };
    }

    static ConnectorProductDesigns.JobView job(String id, String status) {
        return new ConnectorProductDesigns.JobView(id, "CREATE", status, null, null, null, null, null, null, null);
    }

    @Test
    void startAnswers202WithTheJobForTheKeysClient() throws Exception {
        when(designs.start(eq(alice), any())).thenReturn(job("j1", "RUNNING"));
        mvc.perform(post("/api/connect/products/designs").with(as(alice)).contentType("application/json")
                .content("{\"templateId\":\"t-tee\",\"note\":\"Playful\",\"clientRef\":\"bob\"}"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.jobId").value("j1"))
            .andExpect(jsonPath("$.status").value("RUNNING"));
        verify(designs).start(eq(alice), eq(new ConnectorProductDesigns.StartRequest("t-tee", null, null, null, "Playful")));
    }

    @Test
    void pollingAnotherClientsJobIs404() throws Exception {
        when(designs.job("alice", "j-bob")).thenThrow(OrderException.notFound("Design job not found."));
        mvc.perform(get("/api/connect/products/designs/j-bob").with(as(alice)))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.message").value("Design job not found."));
    }

    @Test
    void withoutAKeyEveryRouteIs401() throws Exception {
        mvc.perform(get("/api/connect/products")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/connect/products/designs").contentType("application/json").content("{}"))
            .andExpect(status().isUnauthorized());
        verify(designs, never()).start(any(), any());
    }

    @Test
    void changeApproveDiscardAndImagesUseTheKeysClient() throws Exception {
        when(designs.change(alice, "r1", "Bigger")).thenReturn(job("j2", "RUNNING"));
        mvc.perform(post("/api/connect/products/r1/changes").with(as(alice)).contentType("application/json")
                .content("{\"feedback\":\"Bigger\"}"))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.jobId").value("j2"));

        when(designs.approve(alice, "r1")).thenThrow(new OrderException(403, "This key cannot order."));
        mvc.perform(post("/api/connect/products/r1/approve").with(as(alice))).andExpect(status().isForbidden());

        mvc.perform(delete("/api/connect/products/r1").with(as(alice))).andExpect(status().isNoContent());
        verify(designs).discard("alice", "r1");

        when(designs.image("alice", "r1", 0)).thenReturn(new ConnectorProductDesigns.ImageFile("image/jpeg", new byte[]{7}));
        mvc.perform(get("/api/connect/products/r1/images/0").with(as(alice)))
            .andExpect(status().isOk())
            .andExpect(content().contentType("image/jpeg"))
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(content().bytes(new byte[]{7}));
    }

    @Test
    void anUnavailableAgentIs404OverRest() throws Exception {
        when(designs.start(eq(alice), any())).thenThrow(new ResponseStatusException(
            org.springframework.http.HttpStatus.NOT_FOUND, "Agent not available: stationery"));
        mvc.perform(post("/api/connect/products/designs").with(as(alice)).contentType("application/json")
                .content("{\"templateId\":\"t-card\"}"))
            .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------ MCP

    private McpTool tool(String client, String name) {
        return new ProductDesignConnector.Tools(designs).tools(client).stream()
            .filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    private void calledBy(ConnectorPrincipal p) {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setAttribute(PRINCIPAL, p);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
    }

    @Test
    void theToolsCoverTheWholeDesignLoop() {
        List<String> names = new ProductDesignConnector.Tools(designs).tools("alice").stream().map(McpTool::name).toList();
        assertEquals(List.of("products_list_designable", "products_start_design", "products_get_design_job",
            "products_list_design_jobs", "products_list", "products_get", "products_get_image", "products_get_page", "products_request_change",
            "products_approve", "products_rename", "products_photo_choices", "products_show_on", "products_discard"), names);
    }

    @Test
    void startDesignToolUsesTheCallingKey() throws Exception {
        calledBy(alice);
        when(designs.start(eq(alice), any())).thenReturn(job("j1", "RUNNING"));
        Object out = tool("alice", "products_start_design").handler().apply(json.readTree(
            "{\"templateId\":\"t-tee\",\"colours\":[\"navy\",\"\",\"white\"],\"note\":\"Playful\"}"));
        assertEquals("j1", ((ConnectorProductDesigns.JobView) out).jobId());
        verify(designs).start(alice, new ConnectorProductDesigns.StartRequest("t-tee", null, List.of("navy", "white"), null, "Playful"));
    }

    @Test
    void aToolBuiltForOneClientRefusesAnotherClientsKey() throws Exception {
        calledBy(new ConnectorPrincipal("key-b", "bob", ConnectorKey.SCOPE_CLIENT, "bob"));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
            () -> tool("alice", "products_approve").handler().apply(json.readTree("{\"productId\":\"r1\"}")));
        assertEquals(401, e.getStatusCode().value());
        verify(designs, never()).approve(any(), any());
    }

    @Test
    void readToolsAreScopedToTheirClientAndRefusalsBecomeToolErrors() throws Exception {
        when(designs.job("alice", "j-bob")).thenThrow(OrderException.notFound("Design job not found."));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
            () -> tool("alice", "products_get_design_job").handler().apply(json.readTree("{\"jobId\":\"j-bob\"}")));
        assertEquals(404, e.getStatusCode().value());
        assertEquals("Design job not found.", e.getReason());
    }

    @Test
    void imageToolReturnsBase64() throws Exception {
        when(designs.image("alice", "r1", 2)).thenReturn(new ConnectorProductDesigns.ImageFile("image/png", new byte[]{1, 2, 3}));
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) tool("alice", "products_get_image").handler()
            .apply(json.readTree("{\"productId\":\"r1\",\"index\":2}"));
        assertEquals("image/png", out.get("mime"));
        assertEquals("AQID", out.get("base64"));
    }
}
