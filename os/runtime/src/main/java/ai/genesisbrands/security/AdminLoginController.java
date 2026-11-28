package ai.genesisbrands.security;

import ai.genesisbrands.platform.RegisteredByConfiguration;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;

/**
 * Handles the HTML admin login form at {@code /admin-login.html}.
 * <p>
 * Registered only via {@link ai.genesisbrands.config.AdminLoginConfiguration} — never by
 * component scan — because {@link RegisteredByConfiguration} beans are excluded from
 * scanning by both app bootstraps.
 */
@Controller
@RegisteredByConfiguration
public class AdminLoginController {

    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    public AdminLoginController(AdminAuthHelper adminAuth, AdminSessionService adminSession) {
        this.adminAuth = adminAuth;
        this.adminSession = adminSession;
    }

    /**
     * Validates the submitted credentials. On success, issues the admin session cookie and
     * redirects to {@code /dashboard}. On failure, redirects back to the login page with an
     * {@code error=1} query parameter.
     */
    @PostMapping("/api/admin/login")
    public void login(
        @RequestParam("username") String username,
        @RequestParam("password") String password,
        HttpServletResponse res
    ) throws IOException {
        if (adminAuth.isAdmin(username, password)) {
            adminSession.setSessionCookie(res);
            res.sendRedirect("/dashboard");
        } else {
            res.sendRedirect("/admin-login.html?error=1");
        }
    }

    /**
     * Clears the admin session cookie and redirects to the login page.
     */
    @GetMapping("/api/admin/logout")
    public void logout(HttpServletRequest req, HttpServletResponse res) throws IOException {
        adminSession.invalidateSession(req, res);
        res.sendRedirect("/admin-login.html");
    }
}
