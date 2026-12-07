package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import ai.genesisbrands.fulfilment.library.DesignImages;
import org.springframework.http.MediaType;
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

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Admin operations on My products. The migration reports by default and changes data only with {@code dryRun=false}. */
@RestController
@RequestMapping("/api/admin/fulfilment/products")
public class ProductAdminController {

    private final ProductService products;
    private final ProductDrafts drafts;
    private final CommerceAdminGuard admin;
    private final DesignImages images;

    public ProductAdminController(ProductService products, ProductDrafts drafts, CommerceAdminGuard admin,
                                  DesignImages images) {
        this.products = products;
        this.drafts = drafts;
        this.admin = admin;
        this.images = images;
    }

    /** One client's products, retired ones included, to find a product to remake. */
    @GetMapping
    public List<ProductService.Product> list(@RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        return products.list(clientRef, true);
    }

    /**
     * Read-only: what the client sees for one design, to review a remake. {@code view} is
     * {@code preview} (the flat artwork), {@code two-up} (both sides of a card) or {@code mockup}
     * (with {@code templateId} and {@code photoId}, and an optional {@code colour}).
     */
    @GetMapping("/assets/{assetId}/image")
    public ResponseEntity<byte[]> image(@PathVariable String assetId, @RequestParam String clientRef,
                                        @RequestParam(defaultValue = "preview") String view,
                                        @RequestParam(required = false) String templateId,
                                        @RequestParam(required = false) String photoId,
                                        @RequestParam(required = false) String colour,
                                        HttpServletRequest req) throws IOException {
        admin.require(req);
        return switch (view) {
            case "two-up" -> ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).body(images.twoUp(clientRef, assetId));
            case "mockup" -> ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .body(images.mockup(clientRef, assetId, templateId, photoId, colour, null));
            default -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(images.preview(clientRef, assetId));
        };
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

    /** Takes one client's product off the shelf (a duplicate); nothing is deleted and the client can restore it. */
    @PostMapping("/{id}/retire")
    public ResponseEntity<?> retire(@PathVariable String id, @RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        try {
            return ResponseEntity.ok(products.retire(clientRef, id));
        } catch (OrderException e) {
            return ResponseEntity.status(e.status()).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Publishes a client's draft for them, as Accept does on My products: the proof is approved and
     * the product is ready to order. Free (no AI cost); earlier rounds are archived.
     */
    @PostMapping("/{id}/accept")
    public ResponseEntity<?> accept(@PathVariable String id, @RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        try {
            return ResponseEntity.ok(drafts.accept(clientRef, id));
        } catch (OrderException e) {
            return ResponseEntity.status(e.status()).body(Map.of("error", e.getMessage()));
        }
    }

    /**
     * Gives a client back one included change on a draft (a change that did not do what they asked).
     * Free; it never adds a change beyond the included ones.
     */
    @PostMapping("/{id}/give-back-change")
    public ResponseEntity<?> giveBackChange(@PathVariable String id, @RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        try {
            return ResponseEntity.ok(drafts.giveBackChange(clientRef, id));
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
