package ai.genesisbrands.fulfilment.connect;

import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.connector.mcp.ClientToolContributor;
import ai.genesisbrands.connector.mcp.McpTool;
import ai.genesisbrands.fulfilment.orders.OrderException;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static ai.genesisbrands.connector.mcp.McpTool.integer;
import static ai.genesisbrands.connector.mcp.McpTool.schema;
import static ai.genesisbrands.connector.mcp.McpTool.string;
import static ai.genesisbrands.connector.mcp.McpToolsets.optionalText;
import static ai.genesisbrands.connector.mcp.McpToolsets.text;

/**
 * Product design over the connectors gateway: REST under {@code /api/connect/products} and
 * {@code products_*} tools on the all-agents MCP server, both thin faces over
 * {@link ConnectorProductDesigns} (the same product pipeline as the Shop and the Consultant,
 * origin {@code CONNECTOR}). Both act only for the client the key belongs to. Ordering stays on
 * the {@code resources_*} / {@code orders_*} tools: a product id is a resource id.
 */
public final class ProductDesignConnector {

    private ProductDesignConnector() {}

    public record ChangeBody(String feedback) {}

    @RestController
    @RequestMapping("/api/connect/products")
    @ConditionalOnClass(name = "ai.genesisbrands.connector.mcp.ClientToolContributor")
    public static class Rest {

        private final ConnectorProductDesigns designs;

        public Rest(ConnectorProductDesigns designs) {
            this.designs = designs;
        }

        /** The products the client can design, with colours, materials and the designs left. */
        @GetMapping("/designable")
        public ConnectorProductDesigns.Catalogue designable(HttpServletRequest req) {
            return designs.catalogue(client(req));
        }

        /** Starts a design; poll {@code GET /designs/{jobId}}. Uses one design when the draft is made. */
        @PostMapping("/designs")
        public ResponseEntity<ConnectorProductDesigns.JobView> start(@RequestBody(required = false)
                                                                     ConnectorProductDesigns.StartRequest body,
                                                                     HttpServletRequest req) {
            return ResponseEntity.accepted().body(designs.start(ConnectorPrincipal.from(req), body));
        }

        @GetMapping("/designs")
        public List<ConnectorProductDesigns.JobView> jobs(HttpServletRequest req) {
            return designs.jobs(client(req));
        }

        @GetMapping("/designs/{jobId}")
        public ConnectorProductDesigns.JobView job(@PathVariable String jobId, HttpServletRequest req) {
            return designs.job(client(req), jobId);
        }

        @GetMapping
        public List<ConnectorProductDesigns.ProductView> list(HttpServletRequest req) {
            return designs.products(client(req));
        }

        @GetMapping("/{id}")
        public ConnectorProductDesigns.ProductView get(@PathVariable String id, HttpServletRequest req) {
            return designs.product(client(req), id);
        }

        /** One picture of the product, by its index in {@code images}. */
        @GetMapping("/{id}/images/{index}")
        public ResponseEntity<byte[]> image(@PathVariable String id, @PathVariable int index, HttpServletRequest req) {
            ConnectorProductDesigns.ImageFile f = designs.image(client(req), id, index);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.mime()))
                .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff").body(f.bytes());
        }

        /** One page (from 1) of a book printed from the client's own file ({@code pages} in the product). */
        @GetMapping("/{id}/pages/{number}")
        public ResponseEntity<byte[]> page(@PathVariable String id, @PathVariable int number, HttpServletRequest req) {
            ConnectorProductDesigns.ImageFile f = designs.page(client(req), id, number);
            return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.mime()))
                .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff").body(f.bytes());
        }

        /** A round of changes; included while the design has some left, then one design each. */
        @PostMapping("/{id}/changes")
        public ResponseEntity<ConnectorProductDesigns.JobView> change(@PathVariable String id,
                                                                      @RequestBody(required = false) ChangeBody body,
                                                                      HttpServletRequest req) {
            return ResponseEntity.accepted()
                .body(designs.change(ConnectorPrincipal.from(req), id, body == null ? null : body.feedback()));
        }

        /** Approves and publishes the draft. Needs {@code orders:write}: it approves the proof. */
        @PostMapping("/{id}/approve")
        public ConnectorProductDesigns.ProductView approve(@PathVariable String id, HttpServletRequest req) {
            return designs.approve(ConnectorPrincipal.from(req), id);
        }

        public record NameBody(String name) {}

        /** Renames the product; a blank name goes back to the default one. */
        @PostMapping("/{id}/name")
        public ConnectorProductDesigns.ProductView rename(@PathVariable String id, @RequestBody(required = false) NameBody body,
                                                          HttpServletRequest req) {
            return designs.rename(client(req), id, body == null ? null : body.name());
        }

        /** The photos the product can be shown on ("Show it on…"). */
        @GetMapping("/{id}/photo-choices")
        public List<ai.genesisbrands.fulfilment.photos.ProductPhotoService.PhotoChoice> photoChoices(@PathVariable String id,
                                                                                                     HttpServletRequest req) {
            return designs.photoChoices(client(req), id);
        }

        public record ShowOnBody(String photoId) {}

        /** Shows the product on one of its photo choices first; an empty photoId goes back to the usual one. */
        @PostMapping("/{id}/photo")
        public ConnectorProductDesigns.ProductView showOn(@PathVariable String id, @RequestBody(required = false) ShowOnBody body,
                                                          HttpServletRequest req) {
            return designs.showOn(client(req), id, body == null ? null : body.photoId());
        }

        /** Discards a draft that was never approved. Free. */
        @DeleteMapping("/{id}")
        public ResponseEntity<Void> discard(@PathVariable String id, HttpServletRequest req) {
            designs.discard(client(req), id);
            return ResponseEntity.noContent().build();
        }

        @ExceptionHandler(OrderException.class)
        public ResponseEntity<Map<String, String>> refused(OrderException e) {
            return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
        }

        @ExceptionHandler(ResponseStatusException.class)
        public ResponseEntity<Map<String, String>> refused(ResponseStatusException e) {
            return ResponseEntity.status(e.getStatusCode())
                .body(Map.of("message", e.getReason() == null ? "The request was refused." : e.getReason()));
        }

        private static String client(HttpServletRequest req) {
            return ConnectorPrincipal.from(req).clientUserId();
        }
    }

    @Component
    @ConditionalOnClass(name = "ai.genesisbrands.connector.mcp.ClientToolContributor")
    public static class Tools implements ClientToolContributor {

        private final ConnectorProductDesigns designs;

        public Tools(ConnectorProductDesigns designs) {
            this.designs = designs;
        }

        @Override
        public List<McpTool> tools(String client) {
            Map<String, Object> productOnly = schema(Map.of("productId", string("The product's id")), "productId");
            Map<String, Object> start = new LinkedHashMap<>();
            start.put("templateId", string("From products_list_designable"));
            start.put("colour", string("Optional colour key from the product's colours"));
            start.put("colours", Map.of("type", "array", "items", Map.of("type", "string"),
                "description", "Optional: several colour keys when the buyer picks the colour at order"));
            start.put("stock", string("Optional material key from the product's stocks"));
            start.put("note", string("Optional note to the designer, in the client's words (used when takesNote is true)"));
            return List.of(
                tool("products_list_designable", "List the products you can have designed in your brand (the Shop catalogue), "
                        + "with their colours, materials, from price and the designs you have left this month.",
                    schema(Map.of()), a -> designs.catalogue(client)),
                tool("products_start_design", "Start designing a new product from your brand. Runs for a few minutes: poll "
                        + "products_get_design_job with the returned jobId. Uses one design from your monthly allowance when "
                        + "the draft is made; each design then includes a few rounds of changes.",
                    schema(start, "templateId"),
                    a -> designs.start(principal(client), new ConnectorProductDesigns.StartRequest(text(a, "templateId"),
                        optionalText(a, "colour"), strings(a.get("colours")), optionalText(a, "stock"), optionalText(a, "note")))),
                tool("products_get_design_job", "Check a design run: RUNNING, READY (with the product and its images) or FAILED "
                        + "(with the reason).",
                    schema(Map.of("jobId", string("From products_start_design or products_request_change")), "jobId"),
                    a -> designs.job(client, text(a, "jobId"))),
                tool("products_list_design_jobs", "List your recent design runs, newest first.",
                    schema(Map.of()), a -> designs.jobs(client)),
                tool("products_list", "List your products (\"My products\") with their status, changes left and images.",
                    schema(Map.of()), a -> designs.products(client)),
                tool("products_get", "Get one of your products with its status, changes left and image URLs "
                        + "(fetch them with this same key, or use products_get_image).",
                    productOnly, a -> designs.product(client, text(a, "productId"))),
                tool("products_get_image", "Get one picture of a product as base64, by its index in the product's images.",
                    schema(Map.of("productId", string("The product's id"),
                        "index", integer("The image's index (0 is the first photo)")), "productId", "index"),
                    a -> {
                        var f = designs.image(client, text(a, "productId"), a.path("index").asInt(-1));
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("mime", f.mime());
                        out.put("base64", Base64.getEncoder().encodeToString(f.bytes()));
                        return out;
                    }),
                tool("products_get_page", "Look inside a book printed from your own file: one page as base64, "
                        + "numbered from 1 (the front cover) to the product's pages (the back cover).",
                    schema(Map.of("productId", string("The product's id"),
                        "page", integer("The page number, from 1")), "productId", "page"),
                    a -> {
                        var f = designs.page(client, text(a, "productId"), a.path("page").asInt(-1));
                        Map<String, Object> out = new LinkedHashMap<>();
                        out.put("mime", f.mime());
                        out.put("base64", Base64.getEncoder().encodeToString(f.bytes()));
                        return out;
                    }),
                tool("products_request_change", "Ask for a round of changes to a product's design. Included while the design "
                        + "has changes left (see changesUsed / changesIncluded); after that each round uses one design. "
                        + "Runs for a few minutes: poll products_get_design_job.",
                    schema(Map.of("productId", string("The product's id"),
                        "feedback", string("What to change, in the client's words")), "productId", "feedback"),
                    a -> designs.change(principal(client), text(a, "productId"), text(a, "feedback"))),
                tool("products_approve", "Approve and publish a draft after the client has seen it: it joins the Brand kit "
                        + "and its proof is approved, ready to order. Needs a key with the orders:write scope.",
                    productOnly, a -> designs.approve(principal(client), text(a, "productId"))),
                tool("products_rename", "Give one of your products a name of your own (up to 80 characters). "
                        + "An empty name goes back to the default one.",
                    schema(Map.of("productId", string("The product's id"),
                        "name", string("The new name, or empty for the default")), "productId", "name"),
                    a -> designs.rename(client, text(a, "productId"), a.path("name").asText(""))),
                tool("products_photo_choices", "List the photos a product can be shown on (\"Show it on…\", e.g. a "
                        + "coffee bag or a jar). Fewer than two means there is no choice to make.",
                    productOnly, a -> designs.photoChoices(client, text(a, "productId"))),
                tool("products_show_on", "Show a product on another of its photos (from products_photo_choices). Only "
                        + "the pictures change: the design, the print file and the price stay the same. An empty photoId "
                        + "goes back to the usual photo.",
                    schema(Map.of("productId", string("The product's id"),
                        "photoId", string("From products_photo_choices, or empty for the usual photo")), "productId", "photoId"),
                    a -> designs.showOn(client, text(a, "productId"), a.path("photoId").asText(""))),
                tool("products_discard","Throw away a draft the client does not want. Free; cannot be undone.",
                    productOnly, a -> {
                        designs.discard(client, text(a, "productId"));
                        return Map.of("discarded", true);
                    }));
        }

        /** The calling key, which must be the one these tools were built for. */
        static ConnectorPrincipal principal(String client) {
            var attrs = RequestContextHolder.getRequestAttributes();
            if (attrs instanceof ServletRequestAttributes s) {
                ConnectorPrincipal p = ConnectorPrincipal.from(s.getRequest());
                if (client != null && client.equals(p.clientUserId())) return p;
            }
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Connector key required");
        }

        private static List<String> strings(JsonNode n) {
            if (n == null || !n.isArray()) return null;
            List<String> out = new ArrayList<>();
            n.forEach(x -> {
                if (x.isTextual() && !x.asText().isBlank()) out.add(x.asText());
            });
            return out;
        }

        /** Turns a refused operation into the gateway's tool error, with its message. */
        private static McpTool tool(String name, String description, Map<String, Object> schema, Function<JsonNode, Object> body) {
            return new McpTool(name, description, schema, a -> {
                try {
                    return body.apply(a);
                } catch (OrderException e) {
                    throw new ResponseStatusException(HttpStatus.valueOf(e.status()), e.getMessage());
                }
            });
        }
    }
}
