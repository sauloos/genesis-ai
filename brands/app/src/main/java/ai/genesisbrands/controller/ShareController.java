package ai.genesisbrands.controller;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * Serves the public share page for a brand direction.
 *
 * <p>GET /share/{engagementId}/{direction} — no authentication required. The
 * engagement UUID acts as the access token (same model as the direction thumbnail).
 * The page carries Open Graph meta tags (og:title, og:image, og:description) so
 * the link unfurls on LinkedIn, Twitter/X and other platforms. It also contains
 * social share buttons and a CTA linking to the brand journey.
 *
 * <p>404 is returned when the engagement does not exist or is not in DONE status,
 * and when the direction key is unrecognised.
 */
@Controller
@RequiredArgsConstructor
public class ShareController {

    private final EngagementRepository engagementRepo;
    private final ObjectMapper objectMapper;
    private final org.springframework.beans.factory.ObjectProvider<ai.genesisbrands.service.ClientBrandProvider> brandProvider;

    @org.springframework.beans.factory.annotation.Value("${genesis.product.name:Genesis Brands}")
    private String productName = SharePageHtml.DEFAULT_PRODUCT_NAME;

    @GetMapping(value = "/share/{engagementId}/{direction}", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> sharePage(@PathVariable String engagementId,
                                             @PathVariable String direction,
                                             jakarta.servlet.http.HttpServletRequest request) {
        Engagement e = engagementRepo.findById(engagementId).orElse(null);
        if (e == null || e.getStatus() != Engagement.Status.DONE) {
            return ResponseEntity.notFound().build();
        }

        DirectionOutput dir = findDirection(e, direction);
        if (dir == null) return ResponseEntity.notFound().build();

        String brandName = dir.brief() != null && dir.brief().brand() != null
            ? dir.brief().brand().name() : "Genesis Brand";
        String tagline = dir.copy() != null && dir.copy().tagline() != null
            ? dir.copy().tagline() : "";
        String directionLabel = capitalize(dir.direction());

        // Thumbnail URL — always public once the engagement is DONE.
        String thumbnailUrl = "/api/engagements/" + engagementId
            + "/directions/" + dir.direction().toLowerCase() + "/thumbnail";

        // og:image / twitter:image must be absolute: crawlers do not run scripts or resolve against the page.
        String origin = origin(request);
        String html = SharePageHtml.render(
            engagementId, dir.direction().toLowerCase(),
            brandName, tagline, directionLabel, thumbnailUrl, origin + thumbnailUrl,
            ownerBrand(e), productName
        );
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=3600")
            .header(HttpHeaders.CONTENT_TYPE, "text/html;charset=UTF-8")
            .body(html);
    }

    /** The engagement owner's brand, derived server-side from the stored engagement; null when none. */
    private ai.genesisbrands.service.ClientBrand ownerBrand(Engagement e) {
        ai.genesisbrands.service.ClientBrandProvider p = brandProvider.getIfAvailable();
        if (p == null || e.getClientUserId() == null) return null;
        try {
            return p.brandFor(e.getClientUserId()).orElse(null);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** Scheme and host as the visitor reached us, honouring the proxy's forwarded headers. */
    static String origin(jakarta.servlet.http.HttpServletRequest request) {
        String proto = firstValue(request.getHeader("X-Forwarded-Proto"), request.getScheme());
        String host = firstValue(request.getHeader("X-Forwarded-Host"), request.getHeader("Host"));
        if (host == null) host = request.getServerName();
        return proto + "://" + host;
    }

    private static String firstValue(String header, String fallback) {
        if (header == null || header.isBlank()) return fallback;
        return header.split(",")[0].trim();
    }

    private DirectionOutput findDirection(Engagement e, String direction) {
        if (e.getResultsJson() == null) return null;
        try {
            EngagementResults results = objectMapper.readValue(e.getResultsJson(), EngagementResults.class);
            return results.directions().stream()
                .filter(d -> d.direction().equalsIgnoreCase(direction))
                .findFirst()
                .orElse(null);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
    }
}
