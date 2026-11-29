package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.standing.StandingRun;
import ai.genesisbrands.standing.StandingRunRepository;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Admin-only endpoint returning a unified timeline of recent client activity:
 * engagement lifecycle events and standing-agent runs. Powers /dashboard/activity.
 */
@RestController
@RequestMapping("/api/admin/client-activity")
@RequiredArgsConstructor
@Tag(name = "Client Activity (admin)")
public class ClientActivityController {

    private static final int MAX_EVENTS = 200;

    private final EngagementRepository engagementRepo;
    private final StandingRunRepository standingRunRepo;
    private final ClientUserRepository clientUserRepo;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    /**
     * Returns up to {@value MAX_EVENTS} recent activity events derived from engagements and
     * standing-agent runs, most recent first. Pass {@code clientId} to scope to one client.
     */
    @GetMapping
    @Operation(summary = "Recent client activity timeline")
    public ResponseEntity<List<ActivityEvent>> activity(
            @RequestParam(required = false) String clientId,
            @RequestParam(defaultValue = "200") int limit,
            HttpServletRequest req) {

        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        limit = Math.min(limit, MAX_EVENTS);

        // Build a lazy email lookup from client_users
        Map<String, String> emailByUserId = clientUserRepo.findAll().stream()
                .collect(Collectors.toMap(ClientUser::getId, ClientUser::getEmail, (a, b) -> a));

        List<ActivityEvent> events = new ArrayList<>();

        // --- Engagement events ---
        List<Engagement> engagements = clientId != null
                ? engagementRepo.findAllByClientUserIdOrderByCreatedAtDesc(clientId)
                : engagementRepo.findAllByOrderByCreatedAtDesc();

        for (Engagement e : engagements) {
            String email = resolveEmail(e.getClientEmail(), e.getClientUserId(), emailByUserId);

            // ENGAGEMENT_STARTED event at createdAt
            events.add(new ActivityEvent(
                    e.getCreatedAt(),
                    e.getClientUserId(),
                    email,
                    "ENGAGEMENT_STARTED",
                    "Started brand discovery",
                    Map.of(
                            "engagementId", e.getId(),
                            "source", e.getSource().name(),
                            "status", e.getStatus().name()
                    )
            ));

            // Terminal state events (only when updatedAt is meaningfully after createdAt)
            if (e.getStatus() == Engagement.Status.DONE && isAfter(e.getUpdatedAt(), e.getCreatedAt())) {
                events.add(new ActivityEvent(
                        e.getUpdatedAt(),
                        e.getClientUserId(),
                        email,
                        "ENGAGEMENT_DONE",
                        "Brand discovery complete — 3 directions generated",
                        Map.of("engagementId", e.getId())
                ));
            } else if (e.getStatus() == Engagement.Status.FAILED && isAfter(e.getUpdatedAt(), e.getCreatedAt())) {
                String description = e.getErrorMessage() != null && !e.getErrorMessage().isBlank()
                        ? "Brand discovery failed: " + abbreviate(e.getErrorMessage(), 120)
                        : "Brand discovery failed";
                events.add(new ActivityEvent(
                        e.getUpdatedAt(),
                        e.getClientUserId(),
                        email,
                        "ENGAGEMENT_FAILED",
                        description,
                        Map.of("engagementId", e.getId())
                ));
            }
        }

        // --- Standing-agent run events (last 90 days at most, capped early) ---
        Instant since = Instant.now().minus(90, ChronoUnit.DAYS);
        List<StandingRun> runs = clientId != null
                ? standingRunRepo.findByClientUserIdOrderByStartedAtDesc(clientId, PageRequest.of(0, MAX_EVENTS))
                : standingRunRepo.findByStartedAtGreaterThanEqualOrderByStartedAtDesc(since, PageRequest.of(0, MAX_EVENTS));

        for (StandingRun r : runs) {
            if (StandingRun.SKIPPED.equals(r.getStatus())) continue;
            Instant ts = r.getFinishedAt() != null ? r.getFinishedAt() : r.getStartedAt();
            String email = emailByUserId.getOrDefault(r.getClientUserId(), r.getClientUserId());
            String description = r.getAgentId() + " run " + r.getStatus().toLowerCase();
            if (r.getItemsCreated() > 0) {
                description += " — " + r.getItemsCreated() + " item" + (r.getItemsCreated() == 1 ? "" : "s") + " created";
            }
            events.add(new ActivityEvent(
                    ts,
                    r.getClientUserId(),
                    email,
                    "AGENT_RUN",
                    description,
                    Map.of(
                            "agentId", r.getAgentId(),
                            "runId", r.getId(),
                            "status", r.getStatus(),
                            "trigger", r.getTrigger()
                    )
            ));
        }

        // Sort most recent first, cap at limit
        events.sort(Comparator.comparing(ActivityEvent::timestamp).reversed());
        if (events.size() > limit) {
            return ResponseEntity.ok(events.subList(0, limit));
        }
        return ResponseEntity.ok(events);
    }

    private static String resolveEmail(String directEmail, String userId, Map<String, String> lookup) {
        if (directEmail != null && !directEmail.isBlank()) return directEmail;
        if (userId != null) {
            String found = lookup.get(userId);
            if (found != null) return found;
        }
        return userId != null ? userId : "unknown";
    }

    private static boolean isAfter(Instant a, Instant b) {
        return a != null && b != null && a.isAfter(b.plusSeconds(5));
    }

    private static String abbreviate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    public record ActivityEvent(
            Instant timestamp,
            String clientUserId,
            String clientEmail,
            String eventType,
            String description,
            Map<String, Object> metadata
    ) {}
}
