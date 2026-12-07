package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import ai.genesisbrands.fulfilment.orders.OrderException;

import java.util.List;
import java.util.Map;

/** Admin operations on My products. The migration reports by default and changes data only with {@code dryRun=false}. */
@RestController
@RequestMapping("/api/admin/fulfilment/products")
public class ProductAdminController {

    private final ProductService products;
    private final ProductDrafts drafts;
    private final CommerceAdminGuard admin;

    public ProductAdminController(ProductService products, ProductDrafts drafts, CommerceAdminGuard admin) {
        this.products = products;
        this.drafts = drafts;
        this.admin = admin;
    }

    /** One client's products, retired ones included, to find a product to remake. */
    @GetMapping
    public List<ProductService.Product> list(@RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        return products.list(clientRef, true);
    }

    /**
     * Makes a product's design again after a fault on our side, at no cost to the client. The
     * current artwork stays as an earlier round. Calls the art director and the designer (AI cost).
     * {@code "fresh": "true"} designs from the brief alone instead of revising the current content.
     */
    @PostMapping("/{id}/remake")
    public ResponseEntity<?> remake(@PathVariable String id, @RequestBody(required = false) Map<String, String> body,
                                    HttpServletRequest req) {
        admin.require(req);
        try {
            return ResponseEntity.ok(drafts.remake(id, body == null ? null : body.get("note"),
                body != null && "true".equalsIgnoreCase(body.get("fresh"))));
        } catch (OrderException e) {
            return ResponseEntity.status(e.status()).body(Map.of("error", e.getMessage()));
        }
    }

    /** Turns template-made library assets into products. */
    @PostMapping("/migrate-template-assets")
    public ProductService.Migration migrate(@RequestParam(defaultValue = "true") boolean dryRun, HttpServletRequest req) {
        admin.require(req);
        return products.migrateTemplateAssets(dryRun);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> refused(ResponseStatusException e) {
        return CommerceAdminGuard.error(e);
    }
}
