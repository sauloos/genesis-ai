package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.PricingService.Quote;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintOrderLine;
import ai.genesisbrands.fulfilment.ShippingAddress;
import ai.genesisbrands.fulfilment.ShippingAddressRepository;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * The signed-in client's print orders and saved shipping addresses. The client is always the
 * session's own user; nothing in a request names another client. Responses never carry a partner
 * name, SKU, reference or cost.
 */
@RestController
@RequestMapping("/api/client")
public class ClientOrderController {

    private final PrintOrderService orders;
    private final ShippingAddressRepository addresses;
    private final ClientAuthHelper clientAuth;

    public ClientOrderController(PrintOrderService orders, ShippingAddressRepository addresses, ClientAuthHelper clientAuth) {
        this.orders = orders;
        this.addresses = addresses;
        this.clientAuth = clientAuth;
    }

    // ------------------------------------------------------------ DTOs

    public record LineView(String resourceId, int quantity, BigDecimal unitPrice, BigDecimal lineTotal, String status,
                           String trackingNumber, String trackingUrl, String carrier) {}

    public record OrderView(String id, String status, String currency, BigDecimal subtotal, BigDecimal shipping,
                            BigDecimal tax, BigDecimal total, Instant createdAt, Instant holdUntil, boolean cancellable,
                            List<LineView> lines) {}

    public record PlaceRequest(String quoteId, boolean proofApproved, String idempotencyKey, String shippingAddressId) {}

    public record AddressBody(String label, String name, String company, String line1, String line2, String city,
                              String region, String postalCode, String country, String email, String phone,
                              Boolean defaultAddress) {}

    public record AddressView(String id, String label, String name, String company, String line1, String line2,
                              String city, String region, String postalCode, String country, String email,
                              String phone, boolean defaultAddress) {}

    public record QuoteView(String id, Instant expiresAt, BigDecimal shipping, BigDecimal tax, BigDecimal total, String currency,
                            List<QuoteLineView> lines) {}

    public record QuoteLineView(String resourceId, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {}

    // ------------------------------------------------------------ orders

    @GetMapping("/orders")
    public List<OrderView> list(HttpServletRequest req) {
        return orders.listForClient(clientId(req)).stream().map(this::view).toList();
    }

    @GetMapping("/orders/{id}")
    public OrderView detail(@PathVariable String id, HttpServletRequest req) {
        return view(orders.getForClient(clientId(req), id));
    }

    @PostMapping("/orders")
    public OrderView place(@RequestBody PlaceRequest body, HttpServletRequest req) {
        return view(orders.place(clientId(req), body.quoteId(), body.proofApproved(), body.idempotencyKey(), body.shippingAddressId()));
    }

    @PostMapping("/orders/{id}/cancel")
    public OrderView cancel(@PathVariable String id, HttpServletRequest req) {
        return view(orders.cancelByClient(clientId(req), id));
    }

    /** Fresh quotes (today's prices) for each item of a past order; the client then places one. */
    @PostMapping("/orders/{id}/reorder")
    public List<QuoteView> reorder(@PathVariable String id, HttpServletRequest req) {
        return orders.reorderQuotes(clientId(req), id).stream().map(ClientOrderController::quoteView).toList();
    }

    // ------------------------------------------------------------ addresses

    @GetMapping("/shipping-addresses")
    public List<AddressView> addresses(HttpServletRequest req) {
        return addresses.findByClientRefOrderByCreatedAtAsc(clientId(req)).stream().map(ClientOrderController::addressView).toList();
    }

    @PostMapping("/shipping-addresses")
    public AddressView createAddress(@RequestBody AddressBody body, HttpServletRequest req) {
        String client = clientId(req);
        ShippingAddress a = new ShippingAddress();
        a.setClientRef(client);
        apply(a, body);
        boolean first = addresses.findByClientRefOrderByCreatedAtAsc(client).isEmpty();
        a.setDefaultAddress(first || Boolean.TRUE.equals(body.defaultAddress()));
        a = addresses.save(a);
        if (a.isDefaultAddress()) clearOtherDefaults(client, a.getId());
        return addressView(a);
    }

    @PutMapping("/shipping-addresses/{id}")
    public AddressView updateAddress(@PathVariable String id, @RequestBody AddressBody body, HttpServletRequest req) {
        String client = clientId(req);
        ShippingAddress a = addresses.findByIdAndClientRef(id, client)
            .orElseThrow(() -> OrderException.notFound("Address not found."));
        apply(a, body);
        if (body.defaultAddress() != null) a.setDefaultAddress(body.defaultAddress());
        a = addresses.save(a);
        if (a.isDefaultAddress()) clearOtherDefaults(client, a.getId());
        return addressView(a);
    }

    @DeleteMapping("/shipping-addresses/{id}")
    public Map<String, String> deleteAddress(@PathVariable String id, HttpServletRequest req) {
        ShippingAddress a = addresses.findByIdAndClientRef(id, clientId(req))
            .orElseThrow(() -> OrderException.notFound("Address not found."));
        addresses.delete(a); // placed orders keep their own snapshot of the address
        return Map.of("status", "deleted");
    }

    // ------------------------------------------------------------ helpers

    private void clearOtherDefaults(String client, String keepId) {
        for (ShippingAddress other : addresses.findByClientRefOrderByCreatedAtAsc(client)) {
            if (!other.getId().equals(keepId) && other.isDefaultAddress()) {
                other.setDefaultAddress(false);
                addresses.save(other);
            }
        }
    }

    private static void apply(ShippingAddress a, AddressBody b) {
        if (blank(b.name()) || blank(b.line1()) || blank(b.city()) || blank(b.country()) || b.country().trim().length() != 2) {
            throw OrderException.invalid("Name, first address line, city and a two-letter country are required.");
        }
        a.setLabel(trim(b.label()));
        a.setName(b.name().trim());
        a.setCompany(trim(b.company()));
        a.setLine1(b.line1().trim());
        a.setLine2(trim(b.line2()));
        a.setCity(b.city().trim());
        a.setRegion(trim(b.region()));
        a.setPostalCode(trim(b.postalCode()));
        a.setCountry(b.country().trim().toUpperCase());
        a.setEmail(trim(b.email()));
        a.setPhone(trim(b.phone()));
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private OrderView view(PrintOrder o) {
        Instant now = Instant.now();
        boolean cancellable = PrintOrder.ORDERED.equals(o.getStatus()) && o.getSubmittedAt() == null
            && o.getHoldUntil() != null && now.isBefore(o.getHoldUntil());
        List<LineView> lines = orders.linesOf(o.getId()).stream().map(l -> lineView(l)).toList();
        return new OrderView(o.getId(), o.getStatus(), o.getCurrency(), o.getSubtotal(), o.getShipping(), o.getTax(),
            o.getTotal(), o.getCreatedAt(), o.getHoldUntil(), cancellable, lines);
    }

    private static LineView lineView(PrintOrderLine l) {
        return new LineView(l.getResourceId(), l.getQuantity(), l.getUnitPrice(), l.getLineTotal(), l.getStatus(),
            l.getTrackingNumber(), l.getTrackingUrl(), l.getCarrier());
    }

    private static AddressView addressView(ShippingAddress a) {
        return new AddressView(a.getId(), a.getLabel(), a.getName(), a.getCompany(), a.getLine1(), a.getLine2(),
            a.getCity(), a.getRegion(), a.getPostalCode(), a.getCountry(), a.getEmail(), a.getPhone(), a.isDefaultAddress());
    }

    private static QuoteView quoteView(Quote q) {
        return new QuoteView(q.id(), q.expiresAt(), q.shipping(), q.tax(), q.total(), q.currency(),
            q.lines().stream().map(l -> new QuoteLineView(l.resourceId(), l.quantity(), l.unitPrice(), l.lineTotal())).toList());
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
