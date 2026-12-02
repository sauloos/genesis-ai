package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthFilter;
import ai.genesisbrands.service.ClientAuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import ai.genesisbrands.service.EmailConfirmationService;
import ai.genesisbrands.service.PasswordResetService;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class ClientAuthController {

    private static final int COOKIE_MAX_AGE = 60 * 60 * 24 * 30; // 30 days

    private final ClientAuthService authService;
    private final PasswordResetService resetService;
    private final EmailConfirmationService confirmService;

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@RequestBody AuthRequest req,
                                                  HttpServletRequest httpReq,
                                                  HttpServletResponse res) {
        // The login widget checks these too; the server is the one that counts.
        String email = req.email() == null ? "" : req.email().trim();
        if (email.isEmpty() || email.length() > 254 || !email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            return ResponseEntity.badRequest().body(new AuthResponse(null, null, null, "Enter a valid email address."));
        }
        if (req.password() == null || req.password().length() < PasswordResetService.MIN_PASSWORD_LENGTH) {
            return ResponseEntity.badRequest().body(new AuthResponse(null, null, null,
                "Password must be at least " + PasswordResetService.MIN_PASSWORD_LENGTH + " characters."));
        }
        if (req.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            return ResponseEntity.badRequest().body(new AuthResponse(null, null, null, "Password must be at most 72 characters."));
        }
        try {
            ClientUser user = authService.register(email, req.name(), req.password());
            String token = authService.createSession(user.getId());
            setSessionCookie(res, token);
            confirmService.sendConfirmation(user, origin(httpReq));
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(new AuthResponse(user.getId(), user.getEmail(), user.getName(), null));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new AuthResponse(null, null, null, e.getMessage()));
        }
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@RequestBody AuthRequest req,
                                               HttpServletResponse res) {
        Optional<ClientUser> user = authService.login(req.email(), req.password());
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new AuthResponse(null, null, null, "Invalid email or password."));
        }
        String token = authService.createSession(user.get().getId());
        setSessionCookie(res, token);
        return ResponseEntity.ok(
            new AuthResponse(user.get().getId(), user.get().getEmail(), user.get().getName(), null)
        );
    }

    @PostMapping("/google")
    public ResponseEntity<AuthResponse> google(@RequestBody GoogleAuthRequest req,
                                                HttpServletResponse res) {
        try {
            ClientUser user = authService.loginWithGoogle(req.idToken());
            String token = authService.createSession(user.getId());
            setSessionCookie(res, token);
            return ResponseEntity.ok(new AuthResponse(user.getId(), user.getEmail(), user.getName(), null));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(new AuthResponse(null, null, null, e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED)
                .body(new AuthResponse(null, null, null, e.getMessage()));
        }
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest req, HttpServletResponse res) {
        String token = ClientAuthFilter.extractSessionCookie(req);
        if (token != null) authService.invalidateSession(token);
        Cookie c = new Cookie(ClientAuthFilter.SESSION_COOKIE, "");
        c.setMaxAge(0);
        c.setPath("/");
        c.setHttpOnly(true);
        res.addCookie(c);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public ResponseEntity<MeResponse> me(HttpServletRequest req) {
        String token = ClientAuthFilter.extractSessionCookie(req);
        return authService.validateSession(token)
            .map(u -> ResponseEntity.ok(new MeResponse(true, u.getId(), u.getEmail(), u.getName(), u.emailConfirmed())))
            .orElseGet(() -> ResponseEntity.ok(new MeResponse(false, null, null, null, false)));
    }

    /**
     * The link in the confirmation email. Public (no session, no API key: it is opened from a mail
     * client); the signed token is the credential. Always lands on Home.
     */
    @GetMapping("/confirm-email")
    public ResponseEntity<Void> confirmEmail(@RequestParam(required = false) String token) {
        boolean ok = confirmService.confirm(token).isPresent();
        return ResponseEntity.status(HttpStatus.FOUND)
            .location(java.net.URI.create(ok ? "/live/home?emailConfirmed=1" : "/live/home?emailConfirmError=1"))
            .build();
    }

    /** Signed-in clients ask for the confirmation mail again. 429 when asked too often. */
    @PostMapping("/confirm-email/resend")
    public ResponseEntity<Map<String, String>> resendConfirmation(HttpServletRequest req) {
        Optional<ClientUser> user = authService.validateSession(ClientAuthFilter.extractSessionCookie(req));
        if (user.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Sign in first."));
        }
        if (user.get().emailConfirmed()) return ResponseEntity.ok(Map.of("status", "confirmed"));
        if (!confirmService.resend(user.get(), origin(req))) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(Map.of("error", "Please wait a few minutes before asking again."));
        }
        return ResponseEntity.accepted().body(Map.of("status", "sent"));
    }

    private static String origin(HttpServletRequest http) {
        return http.getScheme() + "://" + http.getServerName()
            + (http.getServerPort() == 80 || http.getServerPort() == 443 ? "" : ":" + http.getServerPort());
    }

    /** Always 202 with the same body, whether or not the account exists. */
    @PostMapping("/password-reset/request")
    public ResponseEntity<Map<String, String>> requestPasswordReset(@RequestBody ResetRequest req,
                                                                    HttpServletRequest http) {
        String fwd = http.getHeader("X-Forwarded-For");
        String ip = fwd != null && !fwd.isBlank() ? fwd.split(",")[0].trim() : http.getRemoteAddr();
        String origin = http.getScheme() + "://" + http.getServerName()
            + (http.getServerPort() == 80 || http.getServerPort() == 443 ? "" : ":" + http.getServerPort());
        try {
            resetService.requestReset(req == null ? null : req.email(), ip, origin);
        } catch (RuntimeException e) {
            // Swallowed on purpose: a different answer would reveal whether the account exists.
        }
        return ResponseEntity.accepted().body(Map.of("status", "accepted"));
    }

    @PostMapping("/password-reset/confirm")
    public ResponseEntity<Map<String, String>> confirmPasswordReset(@RequestBody ResetConfirm req) {
        try {
            resetService.confirm(req.token(), req.password());
            return ResponseEntity.ok(Map.of("status", "ok"));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    private void setSessionCookie(HttpServletResponse res, String token) {
        Cookie c = new Cookie(ClientAuthFilter.SESSION_COOKIE, token);
        c.setMaxAge(COOKIE_MAX_AGE);
        c.setPath("/");
        c.setHttpOnly(true);
        c.setSecure(true);
        res.addCookie(c);
    }

    /** Anonymous visitors get 200 with authenticated=false, so a plain visit never logs a 401. */
    public record MeResponse(boolean authenticated, String id, String email, String name, boolean emailConfirmed) {}
    public record ResetRequest(String email) {}
    public record ResetConfirm(String token, String password) {}
    public record AuthRequest(String email, String name, String password) {}
    public record GoogleAuthRequest(String idToken) {}
    public record AuthResponse(String id, String email, String name, String error) {}
}
