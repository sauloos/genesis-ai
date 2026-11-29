package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Account management endpoints for signed-in clients.
 * All endpoints require a valid client session (resolved via ClientAuthHelper).
 */
@RestController
@RequestMapping("/api/client/account")
@RequiredArgsConstructor
public class AccountController {

    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder();

    private static final Map<String, String> PACKAGE_LABELS = Map.of(
        "package.basic",  "Basic",
        "package.medium", "Growth",
        "package.pro",    "Professional"
    );

    private final ClientAuthHelper clientAuthHelper;
    private final ClientUserRepository userRepo;
    private final ClientGrantRepository grantRepo;

    // ── Profile ───────────────────────────────────────────────────────────────

    @GetMapping("/profile")
    public ProfileResponse profile(HttpServletRequest req) {
        ClientUser client = requireClient(req);
        return ProfileResponse.from(client);
    }

    @PatchMapping("/profile")
    public ProfileResponse updateProfile(@RequestBody UpdateProfileRequest body,
                                         HttpServletRequest req) {
        ClientUser client = requireClient(req);
        boolean changed = false;

        if (body.name() != null && !body.name().isBlank()) {
            client.setName(body.name().trim());
            changed = true;
        }
        if (body.email() != null && !body.email().isBlank()) {
            String newEmail = body.email().trim().toLowerCase();
            if (!newEmail.equals(client.getEmail())) {
                if (userRepo.existsByEmail(newEmail)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "An account with this email already exists.");
                }
                client.setEmail(newEmail);
                changed = true;
            }
        }

        if (changed) {
            client = userRepo.save(client);
        }
        return ProfileResponse.from(client);
    }

    // ── Password ──────────────────────────────────────────────────────────────

    @PostMapping("/change-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@RequestBody ChangePasswordRequest body,
                               HttpServletRequest req) {
        ClientUser client = requireClient(req);

        if (client.getPasswordHash() == null) {
            // Google-only account — no password to change
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "This account uses Google sign-in and has no password.");
        }
        if (body.currentPassword() == null
                || !ENCODER.matches(body.currentPassword(), client.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Current password is incorrect.");
        }
        if (body.newPassword() == null || body.newPassword().length() < 8) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "New password must be at least 8 characters.");
        }

        client.setPasswordHash(ENCODER.encode(body.newPassword()));
        userRepo.save(client);
    }

    // ── Subscription ──────────────────────────────────────────────────────────

    @GetMapping("/subscription")
    public SubscriptionResponse subscription(HttpServletRequest req) {
        ClientUser client = requireClient(req);

        List<ClientGrant> grants =
            grantRepo.findAllByClientUserIdAndGrantKeyStartingWith(client.getId(), "package.");

        // Most recent package grant
        ClientGrant latest = grants.stream()
            .max(Comparator.comparing(ClientGrant::getGrantedAt))
            .orElse(null);

        if (latest == null) {
            return new SubscriptionResponse(null, "Free", null, null);
        }

        String label = PACKAGE_LABELS.getOrDefault(latest.getGrantKey(), latest.getGrantKey());
        return new SubscriptionResponse(latest.getGrantKey(), label,
            latest.getGrantedAt(), latest.getExpiresAt());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private ClientUser requireClient(HttpServletRequest req) {
        return clientAuthHelper.resolve(req)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    // ── DTOs ──────────────────────────────────────────────────────────────────

    public record ProfileResponse(String id, String name, String email, Instant createdAt) {
        static ProfileResponse from(ClientUser u) {
            return new ProfileResponse(u.getId(), u.getName(), u.getEmail(), u.getCreatedAt());
        }
    }

    public record UpdateProfileRequest(String name, String email) {}

    public record ChangePasswordRequest(String currentPassword, String newPassword) {}

    public record SubscriptionResponse(String packageKey, String packageLabel,
                                       Instant createdAt, Instant expiresAt) {}
}
