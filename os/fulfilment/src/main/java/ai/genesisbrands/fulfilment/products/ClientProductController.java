package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * My products for the signed-in client. Proofs, quotes and orders stay on
 * {@code /api/client/resources/{id}}: the ids are the same.
 */
@RestController
@RequestMapping("/api/client/products")
public class ClientProductController {

    private final ProductService products;
    private final ClientAuthHelper clientAuth;

    public ClientProductController(ProductService products, ClientAuthHelper clientAuth) {
        this.products = products;
        this.clientAuth = clientAuth;
    }

    public record UsedIn(String item, int count, List<String> productIds) {}

    @GetMapping
    public List<ProductService.Product> list(@RequestParam(defaultValue = "false") boolean all, HttpServletRequest req) {
        return products.list(clientId(req), all);
    }

    @GetMapping("/{id}")
    public ProductService.Product get(@PathVariable String id, HttpServletRequest req) {
        return products.get(clientId(req), id);
    }

    @GetMapping("/used-in")
    public UsedIn usedIn(@RequestParam String item, HttpServletRequest req) {
        List<String> ids = products.usedIn(clientId(req), item);
        return new UsedIn(item, ids.size(), ids);
    }

    @GetMapping("/usage-counts")
    public Map<String, Integer> usageCounts(HttpServletRequest req) {
        return products.usageCounts(clientId(req));
    }

    @PostMapping("/{id}/retire")
    public ProductService.Product retire(@PathVariable String id, HttpServletRequest req) {
        return products.retire(clientId(req), id);
    }

    @PostMapping("/{id}/restore")
    public ProductService.Product restore(@PathVariable String id, HttpServletRequest req) {
        return products.restore(clientId(req), id);
    }

    private String clientId(HttpServletRequest req) {
        return clientAuth.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }

    @ExceptionHandler(OrderException.class)
    public ResponseEntity<Map<String, String>> refused(OrderException e) {
        return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
    }
}
