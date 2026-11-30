package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The signed-in client's brand as JSON (name, tagline, logo URL, palette, fonts), for chrome such as
 * the app header. Identity is the client session; the brand is read from the tenant's
 * {@link ClientBrandProvider} per request. No session or no brand is an empty object, never an error.
 * Instantiated only via {@code ClientBrandThemeConfiguration}.
 */
@RestController
@RegisteredByConfiguration
@RequestMapping("/api/client/brand")
@RequiredArgsConstructor
@Tag(name = "Client Brand", description = "The signed-in client's brand")
public class ClientBrandController {

    static final String LOGO_PATH = "/api/client/brand/logo";

    private final ClientBrandProvider provider;
    private final ClientAuthHelper clientAuthHelper;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "The client's brand (name, tagline, logoUrl, palette, fonts), or {} when there is none")
    public ResponseEntity<Map<String, Object>> brand(HttpServletRequest req) {
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noCache().cachePrivate())
            .body(view(brandOf(req).orElse(null)));
    }

    @GetMapping("/logo")
    @Operation(summary = "The client's logo when it is inline SVG; 404 when there is none")
    public ResponseEntity<byte[]> logo(HttpServletRequest req) {
        String svg = brandOf(req).map(ClientBrand::logoSvg).filter(s -> !s.isBlank()).orElse(null);
        if (svg == null) return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("image/svg+xml"))
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "sandbox; default-src 'none'; style-src 'unsafe-inline'")
            .cacheControl(CacheControl.noCache().cachePrivate())
            .body(svg.getBytes(StandardCharsets.UTF_8));
    }

    private Optional<ClientBrand> brandOf(HttpServletRequest req) {
        return clientAuthHelper.resolve(req).map(ClientUser::getId).flatMap(provider::brandFor);
    }

    static Map<String, Object> view(ClientBrand b) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (b == null) return out;
        out.put("name", b.name());
        out.put("tagline", b.tagline());
        boolean svg = b.logoSvg() != null && !b.logoSvg().isBlank();
        out.put("logoUrl", svg ? LOGO_PATH : (b.logoUrl() == null || b.logoUrl().isBlank() ? null : b.logoUrl()));
        out.put("palette", b.palette().stream()
            .map(s -> Map.of("hex", s.hex(), "role", s.role() == null ? "" : s.role())).toList());
        out.put("headingFont", b.headingFont());
        out.put("bodyFont", b.bodyFont());
        return out;
    }
}
