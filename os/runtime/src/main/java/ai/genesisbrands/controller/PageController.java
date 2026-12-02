package ai.genesisbrands.controller;

import ai.genesisbrands.model.PageFlow;
import ai.genesisbrands.repository.PageFlowRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

@Controller
public class PageController {

    private static final String SLUG_MARKER = "<!--PF_SLUG_INJECT-->";
    private static final String HEAD_MARKER = "<!--PF_HEAD_INJECT-->";
    private static final String THEME_MARKER = "<!--PF_THEME_INJECT-->";
    private static final String DEFAULT_THEME_STYLES_URL = "/api/themes/active/styles.css";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final PageFlowRepository pageFlowRepo;
    private final String flowRuntimeTemplate = readClasspathResource("static/flow-runtime.html");

    /** Off unless enabled (on in dev); only has an effect when a tenant supplies a ClientBrandProvider. */
    @Value("${genesis.themes.client-variants.enabled:false}")
    private boolean clientVariantsEnabled;

    @Value("${genesis.google-oauth.client-id:}")
    private String googleOauthClientId;

    /** The product's display name, used in page titles. A tenant sets genesis.product.name. */
    @Value("${genesis.product.name:Genesis AI}")
    private String productName;

    private final ai.genesisbrands.service.ThemeService themeService;

    public PageController(PageFlowRepository pageFlowRepo, ai.genesisbrands.service.ThemeService themeService) {
        this.pageFlowRepo = pageFlowRepo;
        this.themeService = themeService;
    }

    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** "Sign in · Product", or just the product when the page has no name. */
    static String pageTitle(String pageName, String product) {
        return pageName == null || pageName.isBlank() ? product : pageName + " \u00b7 " + product;
    }

    private static String readClasspathResource(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Server-rendered so the resolved slug (and root prefix) reach the client even when
     * this page is reached via PageFlowRouteFilter's forward: a forward never updates the
     * browser's own window.location, so a client-side read of location.search always sees
     * null for a /live/<slug>-style request. window.__PF_SLUG__/__PF_ROOT_PREFIX__ are the
     * one channel that works both for that forwarded hit and for a direct ?slug=...
     * navigation. rootPrefix disambiguates a slug shared by two live flows under different
     * prefixes (see PageFlowRepository#findLiveByRoute) — omitted (null) means the default.
     */
    @GetMapping("/flow-runtime.html")
    public ResponseEntity<String> flowRuntime(
            @RequestParam(required = false) String slug, @RequestParam(required = false) String rootPrefix,
            jakarta.servlet.http.HttpServletRequest request) {
        String slugJson;
        String rootPrefixJson;
        String googleClientIdJson;
        try {
            slugJson = JSON.writeValueAsString(slug).replace("</", "<\\/");
            rootPrefixJson = JSON.writeValueAsString(rootPrefix).replace("</", "<\\/");
            googleClientIdJson = JSON.writeValueAsString(googleOauthClientId.isBlank() ? null : googleOauthClientId).replace("</", "<\\/");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        java.util.Optional<PageFlow> liveFlow = slug == null ? java.util.Optional.empty() : pageFlowRepo.findLiveByRoute(rootPrefix, slug);
        String themeStylesUrl = liveFlow.map(PageController::themeStylesUrl).orElse(DEFAULT_THEME_STYLES_URL);
        String title = pageTitle(liveFlow.map(PageFlow::getName).orElse(null), productName);
        String metaDescription = themeService.getActiveMetaDescription().orElse("");
        String headTags = "<title>" + esc(title) + "</title>"
            + "<link rel=\"icon\" href=\"/api/themes/active/favicon\">"
            + (metaDescription.isEmpty() ? "" : "<meta name=\"description\" content=\"" + esc(metaDescription) + "\">")
            + "<meta property=\"og:title\" content=\"" + esc(title) + "\">"
            + (metaDescription.isEmpty() ? "" : "<meta property=\"og:description\" content=\"" + esc(metaDescription) + "\">")
            ;
        // The client's brand variant goes after the theme CSS, only for a signed-in client and only
        // on flows that use the active theme (a flow's own theme override is left alone).
        boolean activeTheme = themeStylesUrl.equals(DEFAULT_THEME_STYLES_URL);
        String brandLink = clientVariantsEnabled && activeTheme
            && ai.genesisbrands.security.ClientAuthFilter.extractSessionCookie(request) != null
            ? "<link rel=\"stylesheet\" href=\"/api/client/brand-theme.css\">" : "";
        String html = flowRuntimeTemplate
            .replace(SLUG_MARKER, "<script>window.__PF_SLUG__ = " + slugJson + "; window.__PF_ROOT_PREFIX__ = " + rootPrefixJson
                + "; window.__PF_GOOGLE_CLIENT_ID__ = " + googleClientIdJson + ";</script>")
            .replace(HEAD_MARKER + "<title>Genesis AI</title>", headTags)
            .replace(THEME_MARKER, "<link rel=\"stylesheet\" href=\"" + themeStylesUrl + "\">" + brandLink);
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).body(html);
    }

    private static String themeStylesUrl(PageFlow flow) {
        return flow.getThemeKey() == null ? DEFAULT_THEME_STYLES_URL : "/api/themes/" + flow.getThemeKey() + "/styles.css";
    }

    @GetMapping("/dashboard")
    public String dashboardPage() {
        return "forward:/dashboard.html";
    }

    @GetMapping("/dashboard/console")
    public String consolePage() { return "forward:/console.html"; }
    @GetMapping("/console")
    public String consoleRedirect() { return "redirect:/dashboard/console"; }

    @GetMapping("/dashboard/training")
    public String trainingPage() { return "forward:/training.html"; }
    @GetMapping("/training")
    public String trainingRedirect() { return "redirect:/dashboard/training"; }

    @GetMapping("/dashboard/questionnaires")
    public String questionnairesPage() { return "forward:/questionnaires.html"; }
    @GetMapping("/questionnaires")
    public String questionnairesRedirect() { return "redirect:/dashboard/questionnaires"; }

    @GetMapping("/dashboard/widget-preview")
    public String widgetPreviewPage() { return "forward:/widget-preview.html"; }

    @GetMapping("/dashboard/knowledge")
    public String knowledgePage() { return "forward:/knowledge.html"; }
    @GetMapping("/knowledge")
    public String knowledgeRedirect() { return "redirect:/dashboard/knowledge"; }

    @GetMapping("/dashboard/products")
    public String productsPage() { return "forward:/products.html"; }
    @GetMapping("/products")
    public String productsRedirect() { return "redirect:/dashboard/products"; }

    @GetMapping("/dashboard/themes")
    public String themesPage() { return "forward:/themes.html"; }
    @GetMapping("/themes")
    public String themesRedirect() { return "redirect:/dashboard/themes"; }

    @GetMapping("/dashboard/agents")
    public String agentsPage() { return "forward:/agents.html"; }
    @GetMapping("/agents")
    public String agentsRedirect() { return "redirect:/dashboard/agents"; }

    @GetMapping("/dashboard/page-flows")
    public String pageFlowsPage() { return "forward:/page-flows.html"; }
    @GetMapping("/page-flows")
    public String pageFlowsRedirect() { return "redirect:/dashboard/page-flows"; }

    @GetMapping("/dashboard/usage")
    public String usagePage() { return "forward:/usage.html"; }

    @GetMapping("/dashboard/subscription-tiers")
    public String subscriptionTiersPage() { return "forward:/subscription-tiers.html"; }

    @GetMapping("/dashboard/team-contacts")
    public String teamContactsPage() { return "forward:/team-contacts.html"; }

    @GetMapping("/dashboard/rss-feeds")
    public String rssFeedsPage() { return "forward:/rss-feeds.html"; }
    @GetMapping("/rss-feeds")
    public String rssFeedsRedirect() { return "redirect:/dashboard/rss-feeds"; }

    @GetMapping("/dashboard/quotas")
    public String quotasPage() { return "forward:/quota.html"; }
    @GetMapping("/quotas")
    public String quotasRedirect() { return "redirect:/dashboard/quotas"; }

    @GetMapping("/dashboard/playground")
    public String playgroundPage() { return "forward:/playground.html"; }
    @GetMapping("/playground")
    public String playgroundRedirect() { return "redirect:/dashboard/playground"; }

    @GetMapping("/dashboard/onboarding")
    public String onboardingPage() { return "forward:/onboarding.html"; }
    @GetMapping("/onboarding")
    public String onboardingRedirect() { return "redirect:/dashboard/onboarding"; }

    @GetMapping("/dashboard/activity")
    public String activityPage() { return "forward:/activity.html"; }

    @GetMapping("/dashboard/clients")
    public String clientsPage() { return "forward:/clients.html"; }

    @GetMapping("/dashboard/engagements/{id}")
    public String engagementDetailPage() { return "forward:/engagement.html"; }

    @GetMapping("/flow/{slug}")
    public String flowRuntimeLegacyRedirect(@PathVariable String slug) { return "redirect:/live/" + slug; }

}
