package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.connector.mcp.ClientToolContributor;
import ai.genesisbrands.connector.mcp.McpTool;
import ai.genesisbrands.fulfilment.LayoutRenderer.Format;
import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.fulfilment.orders.PrintOrderService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static ai.genesisbrands.connector.mcp.McpTool.integer;
import static ai.genesisbrands.connector.mcp.McpTool.object;
import static ai.genesisbrands.connector.mcp.McpTool.schema;
import static ai.genesisbrands.connector.mcp.McpTool.string;
import static ai.genesisbrands.connector.mcp.McpToolsets.optionalText;
import static ai.genesisbrands.connector.mcp.McpToolsets.text;

/**
 * Resources and print orders over the connectors gateway: REST under {@code /api/connect/resources}
 * and {@code /api/connect/orders}, and {@code resources_*} / {@code orders_*} tools on the
 * all-agents MCP server. Both act only for the client the key belongs to. Reading and drafting
 * need any client key; approving a proof, placing and cancelling an order need the opt-in
 * {@code orders:write} scope and go through {@link ConnectorOrdering}.
 */
public final class FulfilmentClientTools {

    private FulfilmentClientTools() {}

    public record CreateBody(String assetId, String templateId) {}

    public record QuoteBody(Integer quantity, String country) {}

    public record PlaceBody(String quoteId, String shippingAddressId) {}

    @RestController
    @RequestMapping("/api/connect")
    @ConditionalOnClass(name = "ai.genesisbrands.connector.mcp.ClientToolContributor")
    public static class Rest {

        private final ResourceService resources;
        private final PrintOrderService orders;
        private final FulfilmentClientApi api;
        private final ConnectorOrdering ordering;

        public Rest(ResourceService resources, PrintOrderService orders, FulfilmentClientApi api, ConnectorOrdering ordering) {
            this.resources = resources;
            this.orders = orders;
            this.api = api;
            this.ordering = ordering;
        }

        /** The client's saved shipping addresses: the ids a quote, an order and a basket checkout take. */
        @GetMapping("/shipping-addresses")
        public Object addresses(HttpServletRequest req) {
            return api.addresses(client(req));
        }

        @GetMapping("/resources/templates")
        public Object templates(HttpServletRequest req) {
            return api.templates(client(req), t -> true);
        }

        @GetMapping("/resources/assets")
        public Object assets(HttpServletRequest req) {
            return api.assets(client(req));
        }

        @GetMapping("/resources")
        public Object list(HttpServletRequest req) {
            return resources.list(client(req)).stream().map(api::resource).toList();
        }

        @PostMapping("/resources")
        public Object create(@RequestBody CreateBody body, HttpServletRequest req) {
            return api.resource(resources.create(client(req), body.assetId(), body.templateId()));
        }

        @GetMapping("/resources/{id}")
        public Object get(@PathVariable String id, HttpServletRequest req) {
            return api.resource(resources.get(client(req), id));
        }

        @PutMapping("/resources/{id}/options")
        public Object options(@PathVariable String id, @RequestBody Map<String, Object> options, HttpServletRequest req) {
            return api.resource(resources.setOptions(client(req), id, options));
        }

        @GetMapping("/resources/{id}/proof")
        public ResponseEntity<byte[]> proof(@PathVariable String id, @RequestParam(defaultValue = "png") String format,
                                            HttpServletRequest req) {
            var file = resources.proof(client(req), id, "pdf".equalsIgnoreCase(format) ? Format.PDF : Format.PNG);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.mime()))
                .cacheControl(CacheControl.noStore()).body(file.bytes());
        }

        @PostMapping("/resources/{id}/quote")
        public Object quote(@PathVariable String id, @RequestBody(required = false) QuoteBody body, HttpServletRequest req) {
            Quote q = resources.quote(client(req), id, body == null ? null : body.quantity(), body == null ? null : body.country());
            return api.quote(q, id);
        }

        /** Needs {@code orders:write}: approving a proof is what lets an order through. */
        @PostMapping("/resources/{id}/approve-proof")
        public Object approve(@PathVariable String id, HttpServletRequest req) {
            ConnectorPrincipal p = ConnectorPrincipal.from(req);
            ordering.requireOrderScope(p);
            return api.resource(resources.approveProof(p.clientUserId(), id));
        }

        @GetMapping("/orders")
        public Object orders(HttpServletRequest req) {
            return orders.listForClient(client(req)).stream().map(api::order).toList();
        }

        @GetMapping("/orders/{id}")
        public Object order(@PathVariable String id, HttpServletRequest req) {
            return api.order(orders.getForClient(client(req), id));
        }

        /** Needs {@code orders:write}, an approved proof, a quote id and an {@code Idempotency-Key} header. */
        @PostMapping("/orders")
        public Object place(@RequestBody PlaceBody body, @RequestHeader(value = "Idempotency-Key", required = false) String idem,
                            HttpServletRequest req) {
            return api.placed(ordering.place(ConnectorPrincipal.from(req), body.quoteId(), body.shippingAddressId(), idem));
        }

        @PostMapping("/orders/{id}/cancel")
        public Object cancel(@PathVariable String id, HttpServletRequest req) {
            return api.order(ordering.cancel(ConnectorPrincipal.from(req), id));
        }

        @ExceptionHandler(OrderException.class)
        public ResponseEntity<Map<String, String>> refused(OrderException e) {
            return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
        }

        private static String client(HttpServletRequest req) {
            return ConnectorPrincipal.from(req).clientUserId();
        }
    }

    @Component
    @ConditionalOnClass(name = "ai.genesisbrands.connector.mcp.ClientToolContributor")
    public static class Tools implements ClientToolContributor {

        private final ResourceService resources;
        private final PrintOrderService orders;
        private final FulfilmentClientApi api;
        private final ConnectorOrdering ordering;

        public Tools(ResourceService resources, PrintOrderService orders, FulfilmentClientApi api, ConnectorOrdering ordering) {
            this.resources = resources;
            this.orders = orders;
            this.api = api;
            this.ordering = ordering;
        }

        @Override
        public List<McpTool> tools(String client) {
            Map<String, Object> idOnly = schema(Map.of("resourceId", string("The resource's id")), "resourceId");
            return List.of(
                tool("shipping_addresses_list", "List your saved shipping addresses. Their ids are what resources_quote, "
                        + "orders_place, basket_quote and basket_checkout take; the default one is marked.",
                    schema(Map.of()), a -> api.addresses(client)),
                tool("resources_list_templates", "List the print products you can make (business cards, flyers, ...) with a from price.",
                    schema(Map.of()), a -> api.templates(client, t -> true)),
                tool("resources_list_assets", "List your brand-kit assets a resource can be made from.",
                    schema(Map.of()), a -> api.assets(client)),
                tool("resources_list", "List your resources: a design set up on a print template.",
                    schema(Map.of()), a -> resources.list(client).stream().map(api::resource).toList()),
                tool("resources_create", "Make a resource from one of your assets and a print template.",
                    schema(Map.of("assetId", string("From resources_list_assets"),
                        "templateId", string("From resources_list_templates")), "assetId", "templateId"),
                    a -> api.resource(resources.create(client, text(a, "assetId"), text(a, "templateId")))),
                tool("resources_set_options", "Set a resource's options (size, stock, colour, decoration, quantity) from its optionChoices. "
                        + "This withdraws any earlier proof approval.",
                    schema(Map.of("resourceId", string("The resource's id"),
                        "options", object("Option values by key")), "resourceId", "options"),
                    a -> api.resource(resources.setOptions(client, text(a, "resourceId"), optionMap(a)))),
                tool("resources_get_proof", "Get the proof of a resource as base64 (png by default, or pdf).",
                    schema(Map.of("resourceId", string("The resource's id"),
                        "format", string("png (default) or pdf")), "resourceId"),
                    a -> {
                        var f = resources.proof(client, text(a, "resourceId"),
                            "pdf".equalsIgnoreCase(optionalText(a, "format")) ? Format.PDF : Format.PNG);
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("mime", f.mime());
                        out.put("base64", Base64.getEncoder().encodeToString(f.bytes()));
                        return out;
                    }),
                tool("resources_quote", "Price a resource: returns a quote id, price and expiry. Needed to place an order.",
                    schema(Map.of("resourceId", string("The resource's id"),
                        "quantity", integer("How many; defaults to the resource's quantity option"),
                        "country", string("Two-letter ship-to country; defaults to your default address")), "resourceId"),
                    a -> api.quote(resources.quote(client, text(a, "resourceId"),
                        a.hasNonNull("quantity") ? a.get("quantity").asInt() : null, optionalText(a, "country")),
                        text(a, "resourceId"))),
                tool("resources_approve_proof", "Approve the proof of a resource after the client has seen it. Needs a key with the orders:write scope.",
                    idOnly, a -> {
                        ordering.requireOrderScope(principal());
                        return api.resource(resources.approveProof(client, text(a, "resourceId")));
                    }),
                tool("orders_list", "List your print orders, newest first.", schema(Map.of()),
                    a -> orders.listForClient(client).stream().map(api::order).toList()),
                tool("orders_get", "Get one print order, with tracking when it has shipped.",
                    schema(Map.of("orderId", string("The order's id")), "orderId"),
                    a -> api.order(orders.getForClient(client, text(a, "orderId")))),
                tool("orders_place", "Place a print order from a quote. Needs a key with the orders:write scope, an approved proof, "
                        + "a quote id, a shipping address id and an idempotency_key (reuse it to retry safely). "
                        + "The order is held for a short window and the client is emailed.",
                    schema(Map.of("quoteId", string("From resources_quote"),
                        "shippingAddressId", string("One of your saved shipping addresses"),
                        "idempotency_key", string("A unique string per intended order")), "quoteId", "shippingAddressId", "idempotency_key"),
                    a -> api.placed(ordering.place(principal(), text(a, "quoteId"), text(a, "shippingAddressId"),
                        optionalText(a, "idempotency_key")))),
                tool("orders_cancel", "Cancel an order that is still within its hold window. Needs the orders:write scope.",
                    schema(Map.of("orderId", string("The order's id")), "orderId"),
                    a -> api.order(ordering.cancel(principal(), text(a, "orderId")))));
        }

        private static ConnectorPrincipal principal() {
            var attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes s) return ConnectorPrincipal.from(s.getRequest());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Connector key required");
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> optionMap(JsonNode a) {
            return new com.fasterxml.jackson.databind.ObjectMapper().convertValue(a.path("options"), Map.class);
        }

        /** Turns a refused order operation into the gateway's tool error, with its message. */
        private static McpTool tool(String name, String description, Map<String, Object> schema,
                                    java.util.function.Function<JsonNode, Object> body) {
            return new McpTool(name, description, schema, a -> guard(() -> body.apply(a)));
        }

        private static Object guard(Supplier<Object> call) {
            try {
                return call.get();
            } catch (OrderException e) {
                throw new ResponseStatusException(HttpStatus.valueOf(e.status()), e.getMessage());
            }
        }
    }
}
