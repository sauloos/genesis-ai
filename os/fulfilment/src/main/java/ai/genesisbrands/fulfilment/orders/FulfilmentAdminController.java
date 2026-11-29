package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.PartnerRoute;
import ai.genesisbrands.fulfilment.PartnerRouteRepository;
import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.fulfilment.PrintOrderLine;
import ai.genesisbrands.fulfilment.PrintOrderRepository;
import ai.genesisbrands.fulfilment.routing.PartnerRouteResolver;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Admin side of fulfilment: the print partners the app adopted, the routing rules that choose
 * between them, and every order with its partner detail. Admin credentials only (the shared
 * X-Api-Key never counts). Partner secrets are never returned, only whether each is configured.
 */
@RestController
@RequestMapping("/api/admin/fulfilment")
public class FulfilmentAdminController {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ObjectProvider<PrintPartner> partners;
    private final PartnerRouteRepository routes;
    private final PrintOrderRepository orders;
    private final PrintOrderService service;
    private final OrderNotifier notifier;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    public FulfilmentAdminController(ObjectProvider<PrintPartner> partners, PartnerRouteRepository routes,
                                     PrintOrderRepository orders, PrintOrderService service, OrderNotifier notifier,
                                     AdminAuthHelper adminAuth, AdminSessionService adminSession) {
        this.partners = partners;
        this.routes = routes;
        this.orders = orders;
        this.service = service;
        this.notifier = notifier;
        this.adminAuth = adminAuth;
        this.adminSession = adminSession;
    }

    public record PartnerView(String id, String displayName, boolean configured, boolean sandbox, String webhookPath) {}

    public record RouteBody(String category, String country, List<String> partnerIds, Integer priority, Boolean active) {}

    public record RouteView(String id, String category, String country, List<String> partnerIds, int priority,
                            boolean active, Instant updatedAt) {}

    public record LineAdminView(String id, String resourceId, String templateId, int quantity, BigDecimal lineTotal,
                                String status, String partnerId, String partnerSku, String partnerRef,
                                BigDecimal partnerCost, String trackingNumber, String trackingUrl, String carrier) {}

    public record OrderAdminView(String id, String clientRef, String status, String currency, BigDecimal total,
                                 Instant createdAt, Instant holdUntil, Instant submittedAt, Instant cancelledAt,
                                 String paymentRef, String error, Integer submitAttempts, List<LineAdminView> lines) {}

    // ------------------------------------------------------------ partners

    @GetMapping("/partners")
    public List<PartnerView> partners(HttpServletRequest req) {
        requireAdmin(req);
        return partners.stream().sorted(Comparator.comparing(PrintPartner::partnerId))
            .map(p -> new PartnerView(p.partnerId(), p.displayName(), p.configured(), p.sandbox(),
                "/api/public/print-partners/" + p.partnerId() + "/webhook")).toList();
    }

    @GetMapping("/settings")
    public Map<String, Object> settings(HttpServletRequest req) {
        requireAdmin(req);
        return Map.of("emailEnabled", notifier.enabled());
    }

    // ------------------------------------------------------------ routes

    @GetMapping("/routes")
    public List<RouteView> routes(HttpServletRequest req) {
        requireAdmin(req);
        return routes.findAll().stream()
            .sorted(Comparator.comparing(PartnerRoute::getCategory).thenComparing(PartnerRoute::getCountry)
                .thenComparingInt(PartnerRoute::getPriority))
            .map(FulfilmentAdminController::routeView).toList();
    }

    @PostMapping("/routes")
    public RouteView createRoute(@RequestBody RouteBody body, HttpServletRequest req) {
        requireAdmin(req);
        return routeView(routes.save(apply(new PartnerRoute(), body)));
    }

    @PutMapping("/routes/{id}")
    public RouteView updateRoute(@PathVariable String id, @RequestBody RouteBody body, HttpServletRequest req) {
        requireAdmin(req);
        PartnerRoute r = routes.findById(id).orElseThrow(() -> OrderException.notFound("Route not found."));
        return routeView(routes.save(apply(r, body)));
    }

    @DeleteMapping("/routes/{id}")
    public Map<String, String> deleteRoute(@PathVariable String id, HttpServletRequest req) {
        requireAdmin(req);
        routes.deleteById(id);
        return Map.of("status", "deleted");
    }

    private PartnerRoute apply(PartnerRoute r, RouteBody b) {
        String category = b.category() == null || b.category().isBlank() ? PartnerRoute.ANY : b.category().trim().toLowerCase(Locale.ROOT);
        String country = b.country() == null || b.country().isBlank() ? PartnerRoute.ANY : b.country().trim().toUpperCase(Locale.ROOT);
        if (!PartnerRoute.ANY.equals(country) && country.length() != 2) {
            throw OrderException.invalid("Country must be a two-letter code or *.");
        }
        List<String> ids = b.partnerIds() == null ? List.of() : b.partnerIds().stream().map(String::trim).filter(s -> !s.isEmpty()).distinct().toList();
        if (ids.isEmpty()) throw OrderException.invalid("Name at least one partner.");
        var known = partners.stream().map(PrintPartner::partnerId).toList();
        for (String id : ids) {
            if (!known.contains(id)) throw OrderException.invalid("Unknown partner: " + id);
        }
        r.setCategory(category);
        r.setCountry(country);
        r.setPartnerIdsJson(write(ids));
        if (b.priority() != null) r.setPriority(b.priority());
        if (b.active() != null) r.setActive(b.active());
        return r;
    }

    private static RouteView routeView(PartnerRoute r) {
        return new RouteView(r.getId(), r.getCategory(), r.getCountry(), PartnerRouteResolver.partnerIds(r),
            r.getPriority(), r.isActive(), r.getUpdatedAt());
    }

    // ------------------------------------------------------------ orders

    @GetMapping("/orders")
    public List<OrderAdminView> orders(@RequestParam(required = false) String status, HttpServletRequest req) {
        requireAdmin(req);
        List<PrintOrder> found = status == null || status.isBlank()
            ? orders.findTop200ByOrderByCreatedAtDesc()
            : orders.findByStatusOrderByCreatedAtDesc(status.trim().toUpperCase(Locale.ROOT));
        return found.stream().limit(200).map(this::view).toList();
    }

    @GetMapping("/orders/{id}")
    public OrderAdminView order(@PathVariable String id, HttpServletRequest req) {
        requireAdmin(req);
        return view(orders.findById(id).orElseThrow(() -> OrderException.notFound("Order not found.")));
    }

    @PostMapping("/orders/{id}/cancel")
    public OrderAdminView cancel(@PathVariable String id, HttpServletRequest req) {
        requireAdmin(req);
        return view(service.cancelByAdmin(id));
    }

    @PostMapping("/orders/{id}/retry")
    public OrderAdminView retry(@PathVariable String id, HttpServletRequest req) {
        requireAdmin(req);
        return view(service.retrySubmission(id));
    }

    private OrderAdminView view(PrintOrder o) {
        List<LineAdminView> lines = service.linesOf(o.getId()).stream().map(FulfilmentAdminController::lineView).toList();
        return new OrderAdminView(o.getId(), o.getClientRef(), o.getStatus(), o.getCurrency(), o.getTotal(),
            o.getCreatedAt(), o.getHoldUntil(), o.getSubmittedAt(), o.getCancelledAt(), o.getPaymentRef(),
            o.getError(), o.getSubmitAttempts(), lines);
    }

    private static LineAdminView lineView(PrintOrderLine l) {
        return new LineAdminView(l.getId(), l.getResourceId(), l.getTemplateId(), l.getQuantity(), l.getLineTotal(),
            l.getStatus(), l.getPartnerId(), l.getPartnerSku(), l.getPartnerRef(), l.getPartnerCost(),
            l.getTrackingNumber(), l.getTrackingUrl(), l.getCarrier());
    }

    // ------------------------------------------------------------ helpers

    private static String write(Object o) {
        try {
            return JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void requireAdmin(HttpServletRequest req) {
        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Admin credentials required");
        }
    }

    @ExceptionHandler(OrderException.class)
    public ResponseEntity<Map<String, String>> refused(OrderException e) {
        return ResponseEntity.status(e.status()).body(Map.of("message", e.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> refused(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", e.getReason() == null ? "Refused" : e.getReason()));
    }
}
