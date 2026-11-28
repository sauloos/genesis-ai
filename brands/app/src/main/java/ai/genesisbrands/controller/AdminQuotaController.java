package ai.genesisbrands.controller;

import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.service.AbilityEntitlements;
import ai.genesisbrands.service.AbilityEntitlements.QuotaStatus;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Admin-only endpoint returning all clients with their current quota status.
 * Powers the /dashboard/quota page.
 */
@RestController
@RequestMapping("/api/admin/quota")
@RequiredArgsConstructor
public class AdminQuotaController {

    private final ClientUserRepository clientUsers;
    private final AbilityEntitlements entitlements;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    @GetMapping("/report")
    public ResponseEntity<List<ClientRow>> report(HttpServletRequest req) {
        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<ClientRow> rows = clientUsers.findAll().stream()
            .map(u -> {
                QuotaStatus q = entitlements.quotaStatus(u.getId());
                return new ClientRow(
                    u.getId(),
                    u.getEmail(),
                    u.getName(),
                    q.tierKey(),
                    q.consultantRoundsPerWeek() - (int) q.consultantRoundsRemaining(),
                    q.consultantRoundsPerWeek(),
                    q.improvementRunsPerMonth() - (int) q.improvementRunsRemaining(),
                    q.improvementRunsPerMonth(),
                    q.assetsPerMonth() - (int) q.assetsRemaining(),
                    q.assetsPerMonth(),
                    q.consultantWarning()
                );
            })
            .sorted((a, b) -> {
                // Clients with a tier first, then by email
                if (a.tierKey() == null && b.tierKey() != null) return 1;
                if (a.tierKey() != null && b.tierKey() == null) return -1;
                return a.email().compareToIgnoreCase(b.email());
            })
            .toList();
        return ResponseEntity.ok(rows);
    }

    public record ClientRow(
            String id,
            String email,
            String name,
            String tierKey,
            int roundsUsed, int roundsTotal,
            int runsUsed, int runsTotal,
            int assetsUsed, int assetsTotal,
            boolean warning) {}
}
