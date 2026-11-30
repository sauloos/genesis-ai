package ai.genesisbrands.controller;

import ai.genesisbrands.model.Theme;
import ai.genesisbrands.service.ThemeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/themes")
@RequiredArgsConstructor
@Tag(name = "Themes", description = "Visual theme management — import, activate, and manage tenant themes")
public class ThemeController {

    private final ThemeService themeService;
    private final ai.genesisbrands.security.AdminAuthHelper adminAuth;

    @GetMapping
    @Operation(summary = "List installed themes; BASE only unless an admin asks for client variants")
    public List<Theme> list(@RequestParam(defaultValue = "false") boolean includeClient,
                            jakarta.servlet.http.HttpServletRequest req) {
        if (includeClient && !adminAuth.isAdminRequest(req)) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "Admin only");
        }
        return themeService.list(includeClient);
    }

    @PostMapping("/{id}/regenerate")
    @Operation(summary = "Rebuild a client theme variant from the client's current brand (admin only)")
    public Theme regenerate(@PathVariable String id, jakarta.servlet.http.HttpServletRequest req) {
        if (!adminAuth.isAdminRequest(req)) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN, "Admin only");
        }
        return themeService.regenerate(id);
    }

    @GetMapping(value = "/active/styles.css", produces = "text/css")
    @Operation(summary = "Serve the active theme's CSS — loaded by all pages via <link>")
    public ResponseEntity<String> activeStyles() {
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("text/css"))
            .cacheControl(CacheControl.noCache().cachePrivate())
            .body(themeService.getActiveCss());
    }

    @GetMapping(value = "/{id}/styles.css", produces = "text/css")
    @Operation(summary = "Serve a specific theme's CSS by id — used by PageFlow pages with a theme override")
    public ResponseEntity<String> styles(@PathVariable String id) {
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("text/css"))
            .cacheControl(CacheControl.noCache().cachePrivate())
            .body(themeService.getCss(id));
    }

    @GetMapping("/active/logo")
    @Operation(summary = "Serve the active theme's logo — falls back to the platform default when the theme has none")
    public ResponseEntity<byte[]> activeLogo() {
        Map.Entry<byte[], String> logo = themeService.getActiveLogo();
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(logo.getValue()))
            .cacheControl(CacheControl.noCache().cachePrivate())
            .body(logo.getKey());
    }

    @GetMapping("/active/favicon")
    @Operation(summary = "Serve the active theme's favicon (falls back to its logo)")
    public ResponseEntity<byte[]> activeFavicon() {
        Map.Entry<byte[], String> icon = themeService.getActiveFavicon();
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(icon.getValue()))
            .cacheControl(org.springframework.http.CacheControl.maxAge(java.time.Duration.ofHours(1)).cachePublic())
            .body(icon.getKey());
    }

    @PutMapping("/{id}/activate")
    @Operation(summary = "Activate a theme — takes effect on next page load")
    public Theme activate(@PathVariable String id) {
        return themeService.activate(id);
    }

    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Import a theme from a zip file produced by the theme module build task")
    public Theme importZip(@RequestParam("file") MultipartFile file) throws IOException {
        return themeService.importZip(file);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a non-built-in, inactive theme")
    public void delete(@PathVariable String id) {
        themeService.delete(id);
    }
}
