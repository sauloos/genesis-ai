package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Theme;
import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ThemeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in client's brand-themed stylesheet. Loaded by a plain {@code <link>}, so it cannot
 * carry the X-Api-Key; {@code ClientBrandThemeExemption} lets it past that filter and identity is
 * the client session cookie. No session, or no brand yet, is an empty 200 so the page falls back
 * to the base theme. Instantiated only via {@code ClientBrandThemeConfiguration}.
 */
@RestController
@RegisteredByConfiguration
@RequestMapping("/api/client/brand-theme.css")
@RequiredArgsConstructor
@Tag(name = "Client Brand Theme", description = "The signed-in client's brand theme variant")
public class ClientBrandThemeController {

    private final ThemeService themeService;
    private final ClientAuthHelper clientAuthHelper;

    @GetMapping(produces = "text/css")
    @Operation(summary = "Serve the signed-in client's theme variant CSS, or empty when there is none")
    public ResponseEntity<String> css(HttpServletRequest req) {
        String css = clientAuthHelper.resolve(req).map(ClientUser::getId)
            .flatMap(themeService::variantFor)
            .map(Theme::getCssContent)
            .orElse("");
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("text/css"))
            .cacheControl(CacheControl.noCache().cachePrivate())
            .body(css);
    }
}
