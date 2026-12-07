package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.connector.mcp.ClientToolContributor;
import ai.genesisbrands.connector.mcp.McpTool;
import ai.genesisbrands.fulfilment.basket.BasketException;
import ai.genesisbrands.fulfilment.basket.BasketService;
import ai.genesisbrands.fulfilment.orders.OrderException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import static ai.genesisbrands.connector.mcp.McpTool.integer;
import static ai.genesisbrands.connector.mcp.McpTool.object;
import static ai.genesisbrands.connector.mcp.McpTool.schema;
import static ai.genesisbrands.connector.mcp.McpTool.string;
import static ai.genesisbrands.connector.mcp.McpToolsets.optionalText;
import static ai.genesisbrands.connector.mcp.McpToolsets.text;

/**
 * The basket over the connectors gateway: REST under {@code /api/connect/basket} and
 * {@code basket_*} tools on the all-agents MCP server. Both act only for the client the key
 * belongs to, in the brand that client has open. Reading and changing the basket and getting a
 * checkout quote need any client key; checkout needs the opt-in {@code orders:write} scope (403)
 * and stays inside the key's monthly spending cap (402), through {@link ConnectorOrdering}.
 */
public final class BasketConnector {

    private BasketConnector() {}

    public record AddBody(String resourceId, Integer quantity, Map<String, Object> options) {}

    public record UpdateBody(Integer quantity, Boolean savedForLater) {}

    public record QuoteBody(String shippingAddressId) {}

    public record CheckoutBody(String quoteId, String shippingAddressId, String idempotencyKey) {}

    @RestController
    @RequestMapping("/api/connect/basket")
    @ConditionalOnClass(name = "ai.genesisbrands.connector.mcp.ClientToolContributor")
    public static class Rest {

        private final BasketService basket;
        private final ConnectorOrdering ordering;

        public Rest(BasketService basket, ConnectorOrdering ordering) {
            this.basket = basket;
            this.ordering = ordering;
        }

        @GetMapping
        public Object get(HttpServletRequest req) {
            return basket.view(client(req));
        }

        @PostMapping("/lines")
        public Object add(@RequestBody AddBody body, HttpServletRequest req) {
            return basket.add(client(req), body.resourceId(), body.quantity(), body.options());
        }

        @PatchMapping("/lines/{lineId}")
        public Object update(@PathVariable String lineId, @RequestBody UpdateBody body, HttpServletRequest req) {
            return basket.update(client(req), lineId, body.quantity(), body.savedForLater());
        }

        @DeleteMapping("/lines/{lineId}")
        public Object remove(@PathVariable String lineId, HttpServletRequest req) {
            return basket.remove(client(req), lineId);
        }

        @PostMapping("/checkout/quote")
        public Object quote(@RequestBody QuoteBody body, HttpServletRequest req) {
            return basket.quote(client(req), body.shippingAddressId());
        }

        /** Needs {@code orders:write}, a quote id and an idempotency key (body or {@code Idempotency-Key} header). */
        @PostMapping("/checkout")
        public Object checkout(@RequestBody CheckoutBody body,
                               @RequestHeader(value = "Idempotency-Key", required = false) String idem,
                               HttpServletRequest req) {
            String key = body.idempotencyKey() != null && !body.idempotencyKey().isBlank() ? body.idempotencyKey() : idem;
            return ordering.checkoutBasket(ConnectorPrincipal.from(req), basket, body.quoteId(), body.shippingAddressId(), key);
        }

        @ExceptionHandler(OrderException.class)
        public ResponseEntity<Map<String, Object>> refused(OrderException e) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("message", e.getMessage());
            if (e instanceof BasketException b) out.put("blockers", b.blockers());
            return ResponseEntity.status(e.status()).body(out);
        }

        private static String client(HttpServletRequest req) {
            return ConnectorPrincipal.from(req).clientUserId();
        }
    }

    @Component
    @ConditionalOnClass(name = "ai.genesisbrands.connector.mcp.ClientToolContributor")
    public static class Tools implements ClientToolContributor {

        private static final ObjectMapper JSON = new ObjectMapper();

        private final BasketService basket;
        private final ConnectorOrdering ordering;

        public Tools(BasketService basket, ConnectorOrdering ordering) {
            this.basket = basket;
            this.ordering = ordering;
        }

        @Override
        public List<McpTool> tools(String client) {
            return List.of(
                tool("basket_get", "Show the basket for the brand the client has open: each product, its price now, its parcel "
                        + "and whether its proof is approved. Prices are never stored; they are worked out each time.",
                    schema(Map.of()), a -> basket.view(client)),
                tool("basket_add", "Add one of your products (from resources_list) to the basket. The same product with the same "
                        + "choices adds to that line. Only size, colour (one the product was approved on) and rush can be chosen here.",
                    schema(Map.of("resourceId", string("The product's id"),
                        "quantity", integer("How many; defaults to the product's smallest quantity"),
                        "options", object("Optional: size, colour, rush")), "resourceId"),
                    a -> basket.add(client, text(a, "resourceId"),
                        a.hasNonNull("quantity") ? a.get("quantity").asInt() : null, options(a))),
                tool("basket_update", "Change a basket line's quantity, or move it to saved for later (savedForLater true) and back.",
                    schema(Map.of("lineId", string("The line's id, from basket_get"),
                        "quantity", integer("The new quantity"),
                        "savedForLater", bool("True to save for later, false to move back to the basket")), "lineId"),
                    a -> basket.update(client, text(a, "lineId"),
                        a.hasNonNull("quantity") ? a.get("quantity").asInt() : null,
                        a.hasNonNull("savedForLater") ? a.get("savedForLater").asBoolean() : null)),
                tool("basket_remove", "Remove a line from the basket.",
                    schema(Map.of("lineId", string("The line's id, from basket_get")), "lineId"),
                    a -> basket.remove(client, text(a, "lineId"))),
                tool("basket_quote", "Price the whole basket for one of your shipping addresses: shipping per parcel, tax, kit "
                        + "free units and print credit. Returns a quote id that checkout needs; it expires.",
                    schema(Map.of("shippingAddressId", string("One of your saved shipping addresses")), "shippingAddressId"),
                    a -> basket.quote(client, text(a, "shippingAddressId"))),
                tool("basket_checkout", "Check out the basket as one order and one payment. Needs a key with the orders:write "
                        + "scope, a quote id from basket_quote, every proof approved and an idempotency_key (reuse it to retry "
                        + "safely). Saved for later lines stay. The order is held for a short window and the client is emailed.",
                    schema(Map.of("quoteId", string("From basket_quote"),
                        "shippingAddressId", string("The address the quote was for"),
                        "idempotency_key", string("A unique string per intended order")), "quoteId", "idempotency_key"),
                    a -> ordering.checkoutBasket(principal(), basket, text(a, "quoteId"),
                        optionalText(a, "shippingAddressId"), optionalText(a, "idempotency_key"))));
        }

        private static Map<String, Object> bool(String description) {
            return Map.of("type", "boolean", "description", description);
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> options(JsonNode a) {
            if (!a.hasNonNull("options")) return null;
            return JSON.convertValue(a.get("options"), Map.class);
        }

        private static ConnectorPrincipal principal() {
            var attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes s) return ConnectorPrincipal.from(s.getRequest());
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Connector key required");
        }

        private static McpTool tool(String name, String description, Map<String, Object> schema, Function<JsonNode, Object> body) {
            return new McpTool(name, description, schema, a -> guard(() -> body.apply(a)));
        }

        /** A refused basket operation becomes the gateway's tool error; blocking lines are named in it. */
        static Object guard(Supplier<Object> call) {
            try {
                return call.get();
            } catch (OrderException e) {
                String message = e.getMessage();
                if (e instanceof BasketException b && !b.blockers().isEmpty()) {
                    StringBuilder sb = new StringBuilder(message);
                    for (BasketService.Blocker x : b.blockers()) sb.append(" [line ").append(x.lineId()).append(": ").append(x.message()).append(']');
                    message = sb.toString();
                }
                throw new ResponseStatusException(HttpStatus.valueOf(e.status()), message);
            }
        }
    }
}
