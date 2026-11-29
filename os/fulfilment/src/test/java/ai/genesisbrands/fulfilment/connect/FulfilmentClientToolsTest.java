package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.mcp.McpTool;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FulfilmentClientToolsTest {

    ResourceService resources = mock(ResourceService.class);
    PrintOrderService orders = mock(PrintOrderService.class);
    FulfilmentClientApi api = mock(FulfilmentClientApi.class);
    ConnectorOrdering ordering = mock(ConnectorOrdering.class);
    FulfilmentClientTools.Tools tools = new FulfilmentClientTools.Tools(resources, orders, api, ordering);
    ObjectMapper json = new ObjectMapper();

    private McpTool tool(String client, String name) {
        return tools.tools(client).stream().filter(t -> t.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void exposesResourceAndOrderTools() {
        var names = tools.tools("c1").stream().map(McpTool::name).toList();
        assertTrue(names.containsAll(List.of("resources_list", "resources_create", "resources_quote", "resources_approve_proof",
            "orders_list", "orders_get", "orders_place", "orders_cancel")));
    }

    @Test
    void listsOnlyTheKeysOwnClientsOrders() {
        when(orders.listForClient("c1")).thenReturn(List.of());
        tool("c1", "orders_list").handler().apply(json.createObjectNode());
        verify(orders).listForClient("c1");
    }

    @Test
    void anotherClientsOrderIsReportedAsNotFound() {
        when(orders.getForClient("c1", "o9"))
            .thenThrow(ai.genesisbrands.fulfilment.orders.OrderException.notFound("Order not found."));
        var args = json.createObjectNode().put("orderId", "o9");
        var e = assertThrows(ResponseStatusException.class, () -> tool("c1", "orders_get").handler().apply(args));
        assertEquals(404, e.getStatusCode().value());
    }

    @Test
    void createUsesTheKeysClient() {
        var args = json.createObjectNode().put("assetId", "a1").put("templateId", "t1");
        tool("c2", "resources_create").handler().apply(args);
        verify(resources).create("c2", "a1", "t1");
    }
}
