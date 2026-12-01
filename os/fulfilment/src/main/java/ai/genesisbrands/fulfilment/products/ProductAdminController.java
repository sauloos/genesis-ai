package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/** Admin operations on My products. The migration reports by default and changes data only with {@code dryRun=false}. */
@RestController
@RequestMapping("/api/admin/fulfilment/products")
public class ProductAdminController {

    private final ProductService products;
    private final CommerceAdminGuard admin;

    public ProductAdminController(ProductService products, CommerceAdminGuard admin) {
        this.products = products;
        this.admin = admin;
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
