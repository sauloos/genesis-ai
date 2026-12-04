package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.ClientBrands;
import ai.genesisbrands.service.EmailVerificationService;
import ai.genesisbrands.service.PaymentService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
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
        "package.pro",    "Professional",
        "plan.starter",   "Starter",
        "plan.growth",    "Growth",
        "plan.pro",       "Professional"
    );

    private final ClientAuthHelper clientAuthHelper;
    private final ClientUserRepository userRepo;
    private final ClientGrantRepository grantRepo;
    private final EmailVerificationService emailVerificationService;
    private final PaymentService paymentService;
    private final ClientBrands clientBrands;
    private final EngagementRepository engagementRepo;

    @Value("${genesis.email.base-url:https://www.genesisbrands.ai}")
    private String baseUrl;

    // ── Profile ───────────────────────────────────────────────────────────────

    @GetMapping("/profile")
    public ProfileResponse profile(HttpServletRequest req) {
        ClientUser client = requireClient(req);
        return ProfileResponse.from(client);
    }

    @PatchMapping("/profile")
    public Map<String, Object> updateProfile(@RequestBody UpdateProfileRequest body,
                                             HttpServletRequest req) {
        ClientUser client = requireClient(req);
        boolean nameChanged = false;

        if (body.name() != null && !body.name().isBlank()) {
            client.setName(body.name().trim());
            nameChanged = true;
        }

        boolean emailChangeRequested = body.email() != null && !body.email().isBlank();
        String newEmail = emailChangeRequested ? body.email().trim().toLowerCase() : null;
        boolean emailDiffers = emailChangeRequested && !newEmail.equals(client.getEmail());

        if (nameChanged && !emailDiffers) {
            client = userRepo.save(client);
        } else if (nameChanged) {
            // Save name immediately; email change is deferred to verification
            client = userRepo.save(client);
        }

        if (emailDiffers) {
            if (userRepo.existsByEmail(newEmail)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An account with this email already exists.");
            }
            Map<String, Object> result = emailVerificationService.requestEmailChange(client.getId(), newEmail);
            // Return profile fields alongside the pending verification info
            Map<String, Object> response = new java.util.LinkedHashMap<>();
            response.put("id", client.getId());
            response.put("name", client.getName());
            response.put("email", client.getEmail());
            response.put("createdAt", client.getCreatedAt());
            response.putAll(result);
            return response;
        }

        return Map.of(
            "id", client.getId(),
            "name", client.getName() != null ? client.getName() : "",
            "email", client.getEmail(),
            "createdAt", client.getCreatedAt()
        );
    }

    /**
     * Public endpoint — no auth required (exempt from ApiKeyFilter via EmailVerifyExemption).
     * Validates the token and redirects the client to their account page with a status flag.
     */
    @GetMapping("/email/verify")
    public org.springframework.http.ResponseEntity<Void> verifyEmail(@RequestParam String token) {
        try {
            emailVerificationService.confirmEmailChange(token);
            return org.springframework.http.ResponseEntity
                .status(HttpStatus.FOUND)
                .location(URI.create("/live/account?emailVerified=true"))
                .build();
        } catch (ResponseStatusException e) {
            return org.springframework.http.ResponseEntity
                .status(HttpStatus.FOUND)
                .location(URI.create("/live/account?emailError=true"))
                .build();
        }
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
        return currentSubscription(grantRepo.findAllByClientUserIdOrderByGrantedAtDesc(client.getId()), Instant.now());
    }

    /** The plan to show: the latest active {@code plan.*} grant (recurring or comped) wins, else the
     *  latest {@code package.*} grant, else Free. */
    static SubscriptionResponse currentSubscription(List<ClientGrant> grants, Instant now) {
        ClientGrant latest = grants.stream()
            .filter(g -> g.getGrantKey() != null && g.getGrantKey().startsWith("plan."))
            .filter(g -> g.getExpiresAt() == null || g.getExpiresAt().isAfter(now))
            .max(Comparator.comparing(ClientGrant::getGrantedAt))
            .orElseGet(() -> grants.stream()
                .filter(g -> g.getGrantKey() != null && g.getGrantKey().startsWith("package."))
                .max(Comparator.comparing(ClientGrant::getGrantedAt))
                .orElse(null));

        if (latest == null) {
            return new SubscriptionResponse(null, "Free", null, null);
        }

        String label = PACKAGE_LABELS.getOrDefault(latest.getGrantKey(), latest.getGrantKey());
        return new SubscriptionResponse(latest.getGrantKey(), label,
            latest.getGrantedAt(), latest.getExpiresAt());
    }

    // ── Billing portal ────────────────────────────────────────────────────────

    /**
     * Creates a Stripe Customer Portal session for the authenticated client and returns
     * its URL. Returns 404 when this client has no active Stripe subscription (e.g. MOCK
     * mode or free-tier client).
     */
    @PostMapping("/billing-portal")
    public Map<String, String> billingPortal(HttpServletRequest req) {
        ClientUser client = requireClient(req);
        String returnUrl = baseUrl + "/live/account";
        String url = paymentService.createBillingPortalSession(client.getId(), returnUrl);
        if (url == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                "No active Stripe subscription found for this account.");
        }
        return Map.of("url", url);
    }

    // ── Brands (legal names) ──────────────────────────────────────────────────

    /** Each of the client's brands with the registered name used on its invoices. */
    @GetMapping("/brands")
    public List<BrandLegalName> brands(HttpServletRequest req) {
        ClientUser client = requireClient(req);
        String active = clientBrands.active(client.getId()).map(ClientBrands.Brand::key).orElse(null);
        return clientBrands.brands(client.getId()).stream()
            .map(b -> new BrandLegalName(b.key(), b.name(), legalNameOf(b), b.key().equals(active)))
            .toList();
    }

    /** Sets (or clears, with a blank value) the registered name on every engagement of one brand. */
    @PatchMapping("/brands/legal-name")
    public BrandLegalName setLegalName(@RequestBody LegalNameRequest body, HttpServletRequest req) {
        ClientUser client = requireClient(req);
        if (body == null || body.brandKey() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a brand.");
        }
        ClientBrands.Brand brand = clientBrands.brands(client.getId()).stream()
            .filter(b -> b.key().equals(body.brandKey())).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Brand not found."));
        String value = body.legalName() == null ? null : body.legalName().strip();
        if (value != null && value.isEmpty()) value = null;
        if (value != null && value.length() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep the legal name under 200 characters.");
        }
        engagementRepo.setLegalName(brand.engagements().stream().map(Engagement::getId).toList(), value);
        return new BrandLegalName(brand.key(), brand.name(), value, false);
    }

    /** The newest engagement's legal name that is set, since every engagement of a brand shares it. */
    static String legalNameOf(ClientBrands.Brand brand) {
        return brand.engagements().stream().map(Engagement::getLegalName)
            .filter(n -> n != null && !n.isBlank()).findFirst().orElse(null);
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

    public record BrandLegalName(String brandKey, String brandName, String legalName, boolean active) {}

    public record LegalNameRequest(String brandKey, String legalName) {}

    public record ChangePasswordRequest(String currentPassword, String newPassword) {}

    public record SubscriptionResponse(String packageKey, String packageLabel,
                                       Instant createdAt, Instant expiresAt) {}
}
