package ai.genesisbrands.controller;

import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.ConsultantThread;
import ai.genesisbrands.repository.ConsultantThreadRepository;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.AgentRegenerationService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/client/consultant")
@RequiredArgsConstructor
public class ConsultantThreadController {

    private final ConsultantThreadRepository threadRepo;
    private final ClientAuthHelper clientAuthHelper;
    private final AgentRegenerationService regenerationService;
    private final ai.genesisbrands.service.ConsultantAccessGuard accessGuard;

    public record ThreadSummary(String id, String title, String engagementId,
                                Instant createdAt, Instant updatedAt) {
        static ThreadSummary from(ConsultantThread t) {
            return new ThreadSummary(t.getId(), t.getTitle(), t.getEngagementId(),
                    t.getCreatedAt(), t.getUpdatedAt());
        }
    }

    @GetMapping("/threads")
    public List<ThreadSummary> list(HttpServletRequest req) {
        ClientUser client = requireClient(req);
        return threadRepo.findByClientUserIdOrderByUpdatedAtDesc(client.getId())
                .stream().map(ThreadSummary::from).collect(Collectors.toList());
    }

    @PostMapping("/threads")
    @ResponseStatus(HttpStatus.CREATED)
    public ThreadSummary create(@RequestBody CreateRequest body, HttpServletRequest req) {
        ClientUser client = requireClient(req);
        if (body.title() == null || body.title().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "title must not be blank");
        }
        ConsultantThread thread = new ConsultantThread();
        thread.setId(UUID.randomUUID().toString());
        thread.setClientUserId(client.getId());
        thread.setEngagementId(body.engagementId());
        thread.setTitle(body.title().trim());
        thread.setCreatedAt(Instant.now());
        thread.setUpdatedAt(Instant.now());
        return ThreadSummary.from(threadRepo.save(thread));
    }

    @GetMapping("/threads/{id}")
    public ThreadSummary get(@PathVariable String id, HttpServletRequest req) {
        ClientUser client = requireClient(req);
        return threadRepo.findByIdAndClientUserId(id, client.getId())
                .map(ThreadSummary::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PatchMapping("/threads/{id}")
    public ThreadSummary rename(@PathVariable String id,
                                @RequestBody RenameRequest body,
                                HttpServletRequest req) {
        ClientUser client = requireClient(req);
        ConsultantThread thread = threadRepo.findByIdAndClientUserId(id, client.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (body.title() == null || body.title().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "title must not be blank");
        }
        thread.setTitle(body.title().trim());
        thread.setUpdatedAt(Instant.now());
        return ThreadSummary.from(threadRepo.save(thread));
    }

    @DeleteMapping("/threads/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String id, HttpServletRequest req) {
        ClientUser client = requireClient(req);
        ConsultantThread thread = threadRepo.findByIdAndClientUserId(id, client.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        threadRepo.delete(thread);
    }

    /**
     * Dispatches a single specialist agent re-run from within a consultant thread.
     * The thread must be linked to an engagement (engagementId not null).
     * Returns the job id so the client can poll {@code GET /api/client/jobs/{jobId}} for status.
     */
    @PostMapping("/threads/{id}/dispatch")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public DispatchResponse dispatch(@PathVariable String id,
                                     @RequestBody DispatchRequest body,
                                     HttpServletRequest req) {
        ClientUser client = requireClient(req);
        ConsultantThread thread = threadRepo.findByIdAndClientUserId(id, client.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (thread.getEngagementId() == null || thread.getEngagementId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thread has no linked engagement");
        }
        if (body.agentId() == null || body.agentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "agentId must not be blank");
        }
        if (body.direction() == null || body.direction().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "direction must not be blank");
        }

        // requestRegeneration validates ownership (engagement.clientUserId == client.id),
        // engagement readiness, the per-slot cap and the in-flight lock — 403/409 on failure.
        AgentRegenerationJob job = regenerationService.requestRegeneration(
                thread.getEngagementId(), body.direction(), body.agentId(),
                body.note(), client.getId(), AgentRegenerationService.Origin.CONSULTANT);

        thread.setUpdatedAt(Instant.now());
        threadRepo.save(thread);

        return new DispatchResponse(job.getId());
    }

    // ── request bodies ────────────────────────────────────────────────────────

    public record CreateRequest(String title, String engagementId) {}

    public record RenameRequest(String title) {}

    public record DispatchRequest(String agentId, String direction, String note) {}

    public record DispatchResponse(String jobId) {}

    // ── helpers ───────────────────────────────────────────────────────────────

    private ClientUser requireClient(HttpServletRequest req) {
        ClientUser client = clientAuthHelper.resolve(req)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        // No Consultant (threads, dispatch) before a package is bought.
        accessGuard.requireAccess(client.getId());
        return client;
    }
}
