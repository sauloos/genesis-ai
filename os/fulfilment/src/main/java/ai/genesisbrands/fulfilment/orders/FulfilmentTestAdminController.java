package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.PrintCreditEntry;
import ai.genesisbrands.fulfilment.credit.PrintCreditService;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Admin tools for print credit and partner test orders: grant a client print credit (comp,
 * goodwill, a test order placed from their own account), see their balances and assets, and send a
 * sandbox-only test order that never takes payment. Admin credentials only.
 */
@RestController
@RequestMapping("/api/admin/fulfilment")
public class FulfilmentTestAdminController {

    private final PrintCreditService credit;
    private final SandboxTestOrders testOrders;
    private final ClientAssetRepository assets;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    public FulfilmentTestAdminController(PrintCreditService credit, SandboxTestOrders testOrders,
                                         ClientAssetRepository assets, AdminAuthHelper adminAuth,
                                         AdminSessionService adminSession) {
        this.credit = credit;
        this.testOrders = testOrders;
        this.assets = assets;
        this.adminAuth = adminAuth;
        this.adminSession = adminSession;
    }

    public record GrantBody(String clientRef, BigDecimal amount, String currency, String note, Integer expiresInMonths) {}

    public record GrantView(String id, String clientRef, BigDecimal amount, String currency, String note, Instant expiresAt) {}

    public record AssetView(String id, String kind, String label, String workspaceId, String stage, Instant createdAt) {}

    @GetMapping("/print-credit")
    public List<PrintCreditService.Balance> balances(@RequestParam String clientRef, HttpServletRequest req) {
        requireAdmin(req);
        return credit.balances(clientRef.trim());
    }

    @PostMapping("/print-credit")
    public GrantView grant(@RequestBody GrantBody b, HttpServletRequest req) {
        requireAdmin(req);
        try {
            PrintCreditEntry g = credit.grantByAdmin(b.clientRef(), b.amount(), b.currency(), b.note(), b.expiresInMonths());
            return new GrantView(g.getId(), g.getClientRef(), g.getAmount(), g.getCurrency(), g.getNote(), g.getExpiresAt());
        } catch (IllegalArgumentException e) {
            throw OrderException.invalid(e.getMessage());
        }
    }

    @GetMapping("/client-assets")
    public List<AssetView> clientAssets(@RequestParam String clientRef, @RequestParam(required = false) String kind,
                                        HttpServletRequest req) {
        requireAdmin(req);
        return assets.findByClientRefOrderByCreatedAtDesc(clientRef.trim()).stream()
            .filter(a -> kind == null || kind.isBlank() || kind.equalsIgnoreCase(a.getKind()))
            .limit(200)
            .map(a -> new AssetView(a.getId(), a.getKind(), a.getLabel(), a.getWorkspaceId(), a.getStage(), a.getCreatedAt()))
            .toList();
    }

    @PostMapping("/test-orders")
    public SandboxTestOrders.Result testOrder(@RequestBody SandboxTestOrders.Request body, HttpServletRequest req) {
        requireAdmin(req);
        return testOrders.place(body);
    }

    @DeleteMapping("/test-orders/{partnerId}/{partnerRef}")
    public Map<String, Object> cancelTestOrder(@PathVariable String partnerId, @PathVariable String partnerRef,
                                               HttpServletRequest req) {
        requireAdmin(req);
        return Map.of("cancelled", testOrders.cancel(partnerId, partnerRef));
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
}
