package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.ConsultantThread;
import ai.genesisbrands.repository.ConsultantThreadRepository;
import ai.genesisbrands.security.ClientAuthHelper;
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

    // ── request bodies ────────────────────────────────────────────────────────

    public record CreateRequest(String title, String engagementId) {}

    public record RenameRequest(String title) {}

    // ── helpers ───────────────────────────────────────────────────────────────

    private ClientUser requireClient(HttpServletRequest req) {
        return clientAuthHelper.resolve(req)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }
}
