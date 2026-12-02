package ai.genesisbrands.contacts;

import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Admin API for the team's email addresses. */
@RestController
@RequestMapping("/api/admin/team-contacts")
@RequiredArgsConstructor
public class TeamContactsController {

    private final TeamContacts contacts;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    public record ContactView(String key, String label, String description, String email, String source) {}

    public record ContactRequest(String email) {}

    @GetMapping
    public ResponseEntity<List<ContactView>> list(HttpServletRequest http) {
        if (!authorized(http)) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(contacts.keys().stream().map(this::view).toList());
    }

    @PutMapping("/{key}")
    public ResponseEntity<?> update(@PathVariable String key, @RequestBody ContactRequest req, HttpServletRequest http) {
        if (!authorized(http)) return ResponseEntity.status(401).build();
        var k = contacts.keyOf(key);
        if (k.isEmpty()) return ResponseEntity.status(404).body(Map.of("error", "Unknown contact key"));
        try {
            contacts.save(key, req == null ? null : req.email());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
        return ResponseEntity.ok(view(k.get()));
    }

    private ContactView view(TeamContactKey k) {
        var r = contacts.resolve(k.key());
        return new ContactView(k.key(), k.label(), k.description(), r.email(), r.source().name());
    }

    private boolean authorized(HttpServletRequest req) {
        return adminAuth.isAdminRequest(req) || adminSession.hasValidSession(req);
    }
}
