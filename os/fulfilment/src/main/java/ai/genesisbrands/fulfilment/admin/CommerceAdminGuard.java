package ai.genesisbrands.fulfilment.admin;

import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Admin gate for the commerce admin APIs ({@code /api/admin/fulfilment/**}), identical to the
 * other admin APIs: HTTP Basic admin credentials or the signed admin session cookie. The shared
 * {@code X-Api-Key} never counts.
 */
@Component
public class CommerceAdminGuard {

    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    public CommerceAdminGuard(AdminAuthHelper adminAuth, AdminSessionService adminSession) {
        this.adminAuth = adminAuth;
        this.adminSession = adminSession;
    }

    /** @throws ResponseStatusException 401 when the request carries no admin credentials */
    public void require(HttpServletRequest req) {
        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Admin credentials required");
        }
    }

    /** A JSON error body the admin pages can show: {@code {"message": "..."}}. */
    public static ResponseEntity<Map<String, Object>> error(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode())
            .body(Map.of("message", e.getReason() == null ? "The request was refused." : e.getReason()));
    }
}
