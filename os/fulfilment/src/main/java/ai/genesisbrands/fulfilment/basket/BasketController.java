package ai.genesisbrands.fulfilment.basket;

import ai.genesisbrands.fulfilment.basket.BasketService.BasketView;
import ai.genesisbrands.fulfilment.basket.BasketService.CheckoutQuote;
import ai.genesisbrands.fulfilment.basket.BasketService.CheckoutResult;
import ai.genesisbrands.fulfilment.orders.OrderException;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The signed-in client's basket for the brand they have open. The client is always the session's
 * own user and the brand is resolved server-side; nothing in a request names another client or
 * brand. Responses never carry a partner name, SKU, reference or cost.
 */
@RestController
@RequestMapping("/api/client/basket")
public class BasketController {

    public record AddBody(String resourceId, Integer quantity, Map<String, Object> options) {}

    public record UpdateBody(Integer quantity, Boolean savedForLater) {}

    public record QuoteBody(String shippingAddressId) {}

    public record CheckoutBody(String quoteId, String idempotencyKey, String shippingAddressId) {}

    private final BasketService basket;
    private final ClientAuthHelper clientAuth;

    public BasketController(BasketService basket, ClientAuthHelper clientAuth) {
        this.basket = basket;
        this.clientAuth = clientAuth;
    }

    @GetMapping
    public BasketView get(HttpServletRequest req) {
        return basket.view(clientId(req));
    }

    @PostMapping("/lines")
    public BasketView add(@RequestBody AddBody body, HttpServletRequest req) {
        return basket.add(clientId(req), body.resourceId(), body.quantity(), body.options());
    }

    @PatchMapping("/lines/{lineId}")
    public BasketView update(@PathVariable String lineId, @RequestBody UpdateBody body, HttpServletRequest req) {
        return basket.update(clientId(req), lineId, body.quantity(), body.savedForLater());
    }

    @DeleteMapping("/lines/{lineId}")
    public BasketView remove(@PathVariable String lineId, HttpServletRequest req) {
        return basket.remove(clientId(req), lineId);
    }

    @PostMapping("/checkout/quote")
    public CheckoutQuote quote(@RequestBody QuoteBody body, HttpServletRequest req) {
        return basket.quote(clientId(req), body.shippingAddressId());
    }

    /** The idempotency key comes in the body, or in an {@code Idempotency-Key} header. */
    @PostMapping("/checkout")
    public CheckoutResult checkout(@RequestBody CheckoutBody body,
                                   @RequestHeader(value = "Idempotency-Key", required = false) String idem,
                                   HttpServletRequest req) {
        String key = body.idempotencyKey() != null && !body.idempotencyKey().isBlank() ? body.idempotencyKey() : idem;
        return basket.checkout(clientId(req), body.quoteId(), key, body.shippingAddressId());
    }

    private String clientId(HttpServletRequest req) {
        return clientAuth.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }

    @ExceptionHandler(OrderException.class)
    public ResponseEntity<Map<String, Object>> refused(OrderException e) {
        return ResponseEntity.status(e.status()).body(refusal(e));
    }

    /** {@code {message}}, plus {@code blockers: [{lineId, message}]} when lines are in the way. */
    static Map<String, Object> refusal(OrderException e) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("message", e.getMessage());
        if (e instanceof BasketException b) out.put("blockers", b.blockers());
        return out;
    }
}
