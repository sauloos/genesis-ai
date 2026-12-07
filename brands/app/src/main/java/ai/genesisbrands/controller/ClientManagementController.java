package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Admin-only endpoint listing all registered clients with a summary of their engagement
 * activity and subscription status. Powers /dashboard/clients.
 */
@RestController
@RequestMapping("/api/admin/clients")
@RequiredArgsConstructor
@Tag(name = "Client Management (admin)")
public class ClientManagementController {

    private static final int MAX_LIMIT = 500;

    private final ClientUserRepository clientUserRepo;
    private final EngagementRepository engagementRepo;
    private final ClientGrantRepository clientGrantRepo;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    /**
     * Returns all clients matching an optional search term, with engagement counts,
     * latest engagement status, and most recent package grant. Sorted by most recently
     * active (latest engagement updatedAt desc), then account createdAt desc.
     */
    @GetMapping
    @Operation(summary = "List all clients with engagement and subscription overview")
    public ResponseEntity<ClientListResponse> clients(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset,
            HttpServletRequest req) {

        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        limit = Math.min(limit, MAX_LIMIT);

        // All engagements grouped by clientUserId (already sorted desc by createdAt from the
        // query, so the first item per key is the most recent engagement for that client).
        Map<String, List<Engagement>> byClient = engagementRepo.findAllByOrderByCreatedAtDesc()
                .stream()
                .filter(e -> e.getClientUserId() != null)
                .collect(Collectors.groupingBy(Engagement::getClientUserId));

        // All grants grouped by clientUserId
        Map<String, List<ClientGrant>> grantsByClient = clientGrantRepo.findAll().stream()
                .filter(g -> g.getClientUserId() != null)
                .collect(Collectors.groupingBy(ClientGrant::getClientUserId));

        // Apply optional search filter (email or name, case-insensitive)
        String lowerSearch = (search != null && !search.isBlank()) ? search.trim().toLowerCase() : null;
        List<ClientUser> users = clientUserRepo.findAll().stream()
                .filter(u -> lowerSearch == null
                        || (u.getEmail() != null && u.getEmail().toLowerCase().contains(lowerSearch))
                        || (u.getName() != null && u.getName().toLowerCase().contains(lowerSearch)))
                .toList();

        // Build rows and sort: most recently active first, then newest account first
        List<ClientRow> rows = users.stream()
                .map(u -> buildRow(u, byClient, grantsByClient))
                .sorted(Comparator
                        .comparing(ClientRow::latestActivity, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(ClientRow::createdAt, Comparator.reverseOrder()))
                .toList();

        int total = rows.size();
        int withEngagement = (int) rows.stream().filter(r -> r.engagementCount() > 0).count();
        int withPaidPlan   = (int) rows.stream().filter(r -> r.packageKey() != null).count();

        int from = Math.min(offset, total);
        int to   = Math.min(from + limit, total);

        return ResponseEntity.ok(new ClientListResponse(total, withEngagement, withPaidPlan, rows.subList(from, to)));
    }

    private ClientRow buildRow(ClientUser user,
                               Map<String, List<Engagement>> byClient,
                               Map<String, List<ClientGrant>> grantsByClient) {

        List<Engagement> engagements = byClient.getOrDefault(user.getId(), List.of());
        Engagement latest = engagements.isEmpty() ? null : engagements.get(0);

        String packageKey = grantsByClient.getOrDefault(user.getId(), List.of()).stream()
                .filter(g -> g.getGrantKey() != null && g.getGrantKey().startsWith("package."))
                .max(Comparator.comparing(ClientGrant::getGrantedAt))
                .map(ClientGrant::getGrantKey)
                .orElse(null);

        return new ClientRow(
                user.getId(),
                user.getEmail(),
                user.getName(),
                user.getCreatedAt(),
                latest != null ? latest.getUpdatedAt() : null,
                engagements.size(),
                latest != null ? latest.getStatus().name() : null,
                latest != null ? latest.getId() : null,
                packageKey
        );
    }

    /** A client's name as it appears on their account (what a business card or signature uses). */
    public record NameRequest(String name) {}

    /** Sets a client's full name for them, e.g. when they ask support to add their surname. */
    @PutMapping("/{clientUserId}/name")
    @Operation(summary = "Set a client's account name")
    public ResponseEntity<Map<String, Object>> setName(@PathVariable String clientUserId,
            @RequestBody NameRequest body, HttpServletRequest req) {
        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        String name = body == null || body.name() == null ? "" : body.name().trim().replaceAll("\\s+", " ");
        if (name.isEmpty() || name.length() > 120 || name.contains("@")) {
            return ResponseEntity.badRequest().body(Map.of("message", "Give a name of up to 120 characters."));
        }
        ClientUser u = clientUserRepo.findById(clientUserId).orElse(null);
        if (u == null) return ResponseEntity.notFound().build();
        u.setName(name);
        clientUserRepo.save(u);
        return ResponseEntity.ok(Map.of("id", u.getId(), "name", name));
    }

    /**
     * Marks every account whose email was never confirmed as confirmed now (accounts that existed
     * before email confirmation shipped). Dry run by default: counts without writing.
     */
    @PostMapping("/email-confirmed/backfill")
    @Operation(summary = "Backfill emailConfirmedAt for accounts with none (dryRun defaults to true)")
    public ResponseEntity<Map<String, Object>> backfillEmailConfirmed(
            @RequestParam(defaultValue = "true") boolean dryRun, HttpServletRequest req) {
        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<ClientUser> pending = clientUserRepo.findAll().stream()
                .filter(u -> u.getEmailConfirmedAt() == null).toList();
        if (!dryRun && !pending.isEmpty()) {
            Instant now = Instant.now();
            pending.forEach(u -> u.setEmailConfirmedAt(now));
            clientUserRepo.saveAll(pending);
        }
        return ResponseEntity.ok(Map.of("count", pending.size(), "dryRun", dryRun));
    }

    public record ClientRow(
            String id,
            String email,
            String name,
            Instant createdAt,
            Instant latestActivity,
            int engagementCount,
            String latestEngagementStatus,
            String latestEngagementId,
            String packageKey
    ) {}

    public record ClientListResponse(
            int total,
            int withEngagement,
            int withPaidPlan,
            List<ClientRow> clients
    ) {}
}
