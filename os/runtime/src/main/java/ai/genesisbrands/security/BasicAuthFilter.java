package ai.genesisbrands.security;

import ai.genesisbrands.platform.AdminNavExtension;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Component
public class BasicAuthFilter extends OncePerRequestFilter {

    private static final Set<String> PROTECTED_PATHS = Set.of(
        "/dashboard", "/dashboard.html",
        "/dashboard/console", "/console", "/console.html",
        "/dashboard/training", "/training", "/training.html",
        "/dashboard/playground", "/playground", "/playground.html",
        "/dashboard/questionnaires", "/questionnaires", "/questionnaires.html",
        "/dashboard/products", "/products", "/products.html",
        "/dashboard/templates", "/templates", "/templates.html",
        "/dashboard/knowledge", "/knowledge", "/knowledge.html",
        "/dashboard/themes", "/themes", "/themes.html",
        "/dashboard/agents", "/agents", "/agents.html",
        "/dashboard/page-flows", "/page-flows", "/page-flows.html",
        "/dashboard/widget-preview", "/widget-preview.html",
        "/dashboard/usage", "/usage.html",
        "/dashboard/subscription-tiers", "/subscription-tiers.html",
        "/dashboard/team-contacts", "/team-contacts.html",
        "/dashboard/rss-feeds", "/rss-feeds.html",
        "/dashboard/quotas", "/quota.html",
        "/dashboard/activity", "/activity.html",
        "/dashboard/clients", "/clients.html",
        "/engagement.html"
    );

    /**
     * Path prefixes whose every sub-path is protected.  Used for pages with dynamic segments,
     * such as {@code /dashboard/engagements/<id>}, where an exact-path set is not practical.
     */
    private static final Set<String> PROTECTED_PREFIXES = Set.of(
        "/dashboard/engagements/"
    );

    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;
    private final Set<String> protectedPaths;

    /**
     * Every admin page a module contributes through {@link AdminNavExtension} is protected too:
     * its {@code /dashboard/<name>} path and the {@code /<name>.html} it forwards to, so a
     * module's admin page needs no edit here.
     */
    public BasicAuthFilter(AdminAuthHelper adminAuth, AdminSessionService adminSession, List<AdminNavExtension> navExtensions) {
        this.adminAuth = adminAuth;
        this.adminSession = adminSession;
        Set<String> paths = new HashSet<>(PROTECTED_PATHS);
        for (AdminNavExtension ext : navExtensions) {
            String path = ext.path();
            if (path == null || !path.startsWith("/dashboard/")) continue;
            paths.add(path);
            paths.add("/" + path.substring("/dashboard/".length()) + ".html");
        }
        this.protectedPaths = Set.copyOf(paths);
    }

    // These paths must always be accessible without authentication.
    private static final Set<String> ALWAYS_ALLOWED = Set.of(
        "/admin-login.html",
        "/api/admin/login",
        "/api/admin/logout"
    );

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {

        String path = req.getRequestURI();

        // Login/logout endpoints and the login page itself are always allowed through.
        if (ALWAYS_ALLOWED.contains(path)) {
            chain.doFilter(req, res);
            return;
        }

        boolean isProtected = protectedPaths.contains(path)
            || PROTECTED_PREFIXES.stream().anyMatch(path::startsWith);
        if (!isProtected) {
            chain.doFilter(req, res);
            return;
        }

        // Accept a valid session cookie (set on a previous successful Basic Auth or form login)
        if (adminSession.hasValidSession(req)) {
            chain.doFilter(req, res);
            return;
        }

        // Accept Basic Auth credentials and issue a session cookie for future requests
        if (adminAuth.isAdminRequest(req)) {
            adminSession.setSessionCookie(res);
            chain.doFilter(req, res);
            return;
        }

        // API calls (e.g. /api/admin/quota/report) return 401 JSON — no redirect.
        if (path.startsWith("/api/")) {
            res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        // Browser page requests redirect to the HTML login form.
        res.sendRedirect("/admin-login.html");
    }
}
