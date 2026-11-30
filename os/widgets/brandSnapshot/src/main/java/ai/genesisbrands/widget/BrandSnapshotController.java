package ai.genesisbrands.widget;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The brand snapshot widget's own backend. The client is always the session's; the brand is read
 * from the tenant's {@link ClientBrandProvider} per call and never from the request. An app with
 * no provider answers an empty snapshot, so it still starts and the widget shows its empty state.
 */
@RestController
@RequestMapping("/api/client/brand-snapshot")
public class BrandSnapshotController {

    static final String ASSET_URL_PREFIX = "/api/assets/";
    private static final int MAX_LOGO_BYTES = 8 * 1024 * 1024;

    private final ObjectProvider<ClientBrandProvider> provider;
    private final ClientAuthHelper clientAuth;
    private final BlobStorageService blobs;

    public BrandSnapshotController(ObjectProvider<ClientBrandProvider> provider, ClientAuthHelper clientAuth,
                                   BlobStorageService blobs) {
        this.provider = provider;
        this.clientAuth = clientAuth;
        this.blobs = blobs;
    }

    /** The brand as the widget shows it; {@code {}} when the client has none yet. */
    @GetMapping
    public Map<String, Object> snapshot(HttpServletRequest req) {
        Optional<ClientBrand> brand = brandOf(clientId(req));
        Map<String, Object> out = new LinkedHashMap<>();
        if (brand.isEmpty()) return out;
        ClientBrand b = brand.get();
        out.put("name", b.name());
        out.put("tagline", b.tagline());
        out.put("headingFont", b.headingFont());
        out.put("bodyFont", b.bodyFont());
        out.put("palette", palette(b));
        out.put("logoUrl", hasLogo(b) ? "/api/client/brand-snapshot/logo?v=" + enc(b.version()) : null);
        out.put("version", b.version());
        return out;
    }

    /** The logo image: the inline SVG, or the stored raster the brand points at. */
    @GetMapping("/logo")
    public ResponseEntity<byte[]> logo(HttpServletRequest req) {
        ClientBrand b = brandOf(clientId(req))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No logo"));
        if (b.logoSvg() != null && !b.logoSvg().isBlank()) {
            return file(b.logoSvg().getBytes(StandardCharsets.UTF_8), "image/svg+xml");
        }
        String url = b.logoUrl();
        if (url == null || !url.startsWith(ASSET_URL_PREFIX) || url.contains("..")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No logo");
        }
        try {
            byte[] bytes = blobs.download(url.substring(ASSET_URL_PREFIX.length()));
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_LOGO_BYTES) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No logo");
            }
            return file(bytes, mime(bytes));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No logo");
        }
    }

    static List<Map<String, String>> palette(ClientBrand b) {
        List<Map<String, String>> out = new ArrayList<>();
        int i = 1;
        for (ClientBrand.Swatch s : b.palette()) {
            Map<String, String> m = new LinkedHashMap<>();
            String role = s.role() == null || s.role().isBlank() ? null : s.role().toLowerCase(Locale.ROOT);
            m.put("name", role == null ? "Colour " + i : Character.toUpperCase(role.charAt(0)) + role.substring(1));
            m.put("role", role);
            m.put("hex", s.hex());
            out.add(m);
            i++;
        }
        return out;
    }

    private static boolean hasLogo(ClientBrand b) {
        return (b.logoSvg() != null && !b.logoSvg().isBlank())
            || (b.logoUrl() != null && b.logoUrl().startsWith(ASSET_URL_PREFIX));
    }

    private Optional<ClientBrand> brandOf(String clientId) {
        ClientBrandProvider p = provider.getIfAvailable();
        return p == null ? Optional.empty() : p.brandFor(clientId);
    }

    private String clientId(HttpServletRequest req) {
        return clientAuth.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }

    private static String enc(String v) {
        return v == null ? "" : java.net.URLEncoder.encode(v, StandardCharsets.UTF_8);
    }

    private static ResponseEntity<byte[]> file(byte[] data, String mime) {
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(mime))
            .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
            .body(data);
    }

    static String mime(byte[] b) {
        if (b.length > 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8) return "image/jpeg";
        if (b.length > 11 && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        return "image/png";
    }
}
