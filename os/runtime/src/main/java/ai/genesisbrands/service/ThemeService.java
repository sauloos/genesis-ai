package ai.genesisbrands.service;

import ai.genesisbrands.model.Theme;
import ai.genesisbrands.repository.ThemeRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Service
@RequiredArgsConstructor
public class ThemeService {

    private static final Logger log = LoggerFactory.getLogger(ThemeService.class);

    private final ThemeRepository themeRepository;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<ClientBrandProvider> brandProvider;

    @PostConstruct
    public void autoImportBuiltInThemes() {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        try {
            Resource[] manifests = resolver.getResources("classpath*:/themes/*/theme.json");
            for (Resource manifest : manifests) {
                try {
                    importBuiltIn(manifest);
                } catch (Exception e) {
                    log.warn("Failed to import built-in theme from {}: {}", manifest.getURL(), e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("Failed to scan built-in themes: {}", e.getMessage());
        }

        // If nothing is active yet, activate genesis-brands (or first available)
        if (themeRepository.findByActiveTrue().isEmpty()) {
            themeRepository.findById("genesis-brands")
                .or(() -> themeRepository.findAll().stream().findFirst())
                .ifPresent(t -> {
                    t.setActive(true);
                    themeRepository.save(t);
                    log.info("Auto-activated theme: {}", t.getId());
                });
        }
    }

    private void importBuiltIn(Resource manifest) throws IOException {
        String manifestPath = manifest.getURL().toString();
        String themeDirPrefix = manifestPath.substring(0, manifestPath.lastIndexOf('/') + 1);

        JsonNode meta = objectMapper.readTree(manifest.getInputStream());
        String id = meta.get("id").asText();

        boolean existed = themeRepository.existsById(id);
        Theme theme = themeRepository.findById(id).orElse(new Theme());
        // Never overwrite a user-imported theme that happens to share an id with a built-in one
        if (existed && !theme.isBuiltIn()) return;

        String cssPath = themeDirPrefix + "theme.css";
        Resource cssResource = new PathMatchingResourcePatternResolver().getResource(cssPath);
        String css = cssResource.exists()
            ? new String(cssResource.getInputStream().readAllBytes(), StandardCharsets.UTF_8) : "";

        theme.setId(id);
        theme.setName(meta.get("name").asText());
        theme.setVersion(meta.get("version").asText());
        theme.setDescription(meta.has("description") ? meta.get("description").asText() : "");
        theme.setBuiltIn(true);
        theme.setCssContent(css);

        theme.setMetaDescription(meta.has("metaDescription") ? meta.get("metaDescription").asText() : theme.getMetaDescription());
        for (String fav : List.of("favicon.svg", "favicon.png", "favicon.ico")) {
            Resource candidate = new PathMatchingResourcePatternResolver().getResource(themeDirPrefix + fav);
            if (candidate.exists()) {
                try {
                    theme.setFaviconContent(candidate.getInputStream().readAllBytes());
                    theme.setFaviconContentType(faviconType(fav));
                } catch (IOException e) {
                    log.warn("Failed to read favicon for theme {}: {}", id, e.getMessage());
                }
                break;
            }
        }

        findLogoResource(themeDirPrefix).ifPresent(logo -> {
            try {
                theme.setLogoContent(logo.getInputStream().readAllBytes());
                theme.setLogoContentType(logo.getFilename().endsWith(".svg") ? "image/svg+xml" : "image/png");
            } catch (IOException e) {
                log.warn("Failed to read logo for theme {}: {}", id, e.getMessage());
            }
        });

        themeRepository.save(theme);
        log.info("Synced built-in theme: {}", id);
    }

    private static String faviconType(String filename) {
        return filename.endsWith(".svg") ? "image/svg+xml" : filename.endsWith(".ico") ? "image/x-icon" : "image/png";
    }

    /**
     * The active theme's favicon; falls back to the platform's square mark, and only then to the
     * logo. A logo is usually a wordmark, which a browser squashes into an unreadable tab icon.
     */
    public Map.Entry<byte[], String> getActiveFavicon() {
        return themeRepository.findByActiveTrue()
            .filter(t -> t.getFaviconContent() != null)
            .map(t -> (Map.Entry<byte[], String>) new AbstractMap.SimpleEntry<>(t.getFaviconContent(), t.getFaviconContentType()))
            .or(this::loadDefaultFavicon)
            .orElseGet(this::getActiveLogo);
    }

    private Optional<Map.Entry<byte[], String>> loadDefaultFavicon() {
        ClassPathResource res = new ClassPathResource("static/favicon.svg");
        if (!res.exists()) return Optional.empty();
        try {
            return Optional.of(new AbstractMap.SimpleEntry<>(res.getInputStream().readAllBytes(), "image/svg+xml"));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** The active theme's meta description, if it supplies one. */
    public Optional<String> getActiveMetaDescription() {
        return themeRepository.findByActiveTrue()
            .map(Theme::getMetaDescription)
            .filter(d -> d != null && !d.isBlank());
    }

    private Optional<Resource> findLogoResource(String themeDirPrefix) {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        for (String filename : List.of("logo.svg", "logo.png")) {
            Resource candidate = resolver.getResource(themeDirPrefix + filename);
            if (candidate.exists()) return Optional.of(candidate);
        }
        return Optional.empty();
    }

    /**
     * The active theme's logo, or the platform default when the theme doesn't ship its own —
     * a theme becomes fully self-contained (colors + logo) only when it chooses to override this.
     */
    public Map.Entry<byte[], String> getActiveLogo() {
        return themeRepository.findByActiveTrue()
            .filter(t -> t.getLogoContent() != null)
            .map(t -> (Map.Entry<byte[], String>) new AbstractMap.SimpleEntry<>(t.getLogoContent(), t.getLogoContentType()))
            .orElseGet(this::loadDefaultLogo);
    }

    private Map.Entry<byte[], String> loadDefaultLogo() {
        try {
            byte[] bytes = new ClassPathResource("static/logo.png").getInputStream().readAllBytes();
            return new AbstractMap.SimpleEntry<>(bytes, "image/png");
        } catch (IOException e) {
            throw new IllegalStateException("Default platform logo is missing from classpath", e);
        }
    }

    /** Installed BASE themes; client variants are hidden. */
    public List<Theme> list() {
        return list(false);
    }

    public List<Theme> list(boolean includeClientVariants) {
        return themeRepository.findAll().stream()
            .filter(t -> includeClientVariants || !t.isClientVariant())
            .toList();
    }

    /**
     * True when the active theme is one of the platform's shipped built-ins (or when
     * there is no active theme at all — a bare platform instance with nothing to
     * customize). False only when the tenant has imported a bespoke theme zip, which is
     * the one point in the theming system that's genuinely tenant-authored rather than
     * platform-provided.
     */
    public boolean isActiveThemeCore() {
        return themeRepository.findByActiveTrue().map(Theme::isBuiltIn).orElse(true);
    }

    public String getActiveCss() {
        return themeRepository.findByActiveTrue()
            .map(Theme::getCssContent)
            .orElse("");
    }

    public String getCss(String id) {
        return themeRepository.findById(id)
            .map(Theme::getCssContent)
            .orElse("");
    }

    @Transactional
    public Theme activate(String id) {
        Theme theme = themeRepository.findById(id)
            .orElseThrow(() -> new IllegalArgumentException("Theme not found: " + id));
        if (theme.isClientVariant()) {
            throw new IllegalStateException("A client theme variant can never be activated globally");
        }
        themeRepository.deactivateAllExcept(id);
        theme.setActive(true);
        return themeRepository.save(theme);
    }

    @Transactional
    public Theme importZip(MultipartFile file) throws IOException {
        String themeId = null;
        String themeName = null;
        String themeVersion = null;
        String themeDescription = "";
        String themeCss = "";
        byte[] logoPng = null;
        byte[] logoSvg = null;
        String themeMetaDescription = null;
        byte[] favicon = null;
        String faviconType = null;

        try (ZipInputStream zis = new ZipInputStream(file.getInputStream())) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.endsWith("theme.json")) {
                    JsonNode meta = objectMapper.readTree(zis.readAllBytes());
                    themeId = meta.get("id").asText();
                    themeName = meta.get("name").asText();
                    themeVersion = meta.get("version").asText();
                    themeDescription = meta.has("description") ? meta.get("description").asText() : "";
                    themeMetaDescription = meta.has("metaDescription") ? meta.get("metaDescription").asText() : null;
                } else if (name.endsWith("theme.css")) {
                    themeCss = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                } else if (name.endsWith("favicon.svg") || name.endsWith("favicon.png") || name.endsWith("favicon.ico")) {
                    favicon = zis.readAllBytes();
                    faviconType = faviconType(name);
                } else if (name.endsWith("logo.svg")) {
                    logoSvg = zis.readAllBytes();
                } else if (name.endsWith("logo.png")) {
                    logoPng = zis.readAllBytes();
                }
                zis.closeEntry();
            }
        }

        byte[] logoContent = logoSvg != null ? logoSvg : logoPng;
        String logoContentType = logoSvg != null ? "image/svg+xml" : (logoPng != null ? "image/png" : null);

        if (themeId == null) throw new IllegalArgumentException("Invalid theme zip: missing theme.json");

        Theme theme = themeRepository.findById(themeId).orElse(new Theme());
        if (theme.isClientVariant()) throw new IllegalArgumentException("Theme id is reserved for a client variant: " + themeId);
        theme.setId(themeId);
        theme.setName(themeName);
        theme.setVersion(themeVersion);
        theme.setDescription(themeDescription);
        theme.setCssContent(themeCss);
        theme.setBuiltIn(false);
        if (themeMetaDescription != null) theme.setMetaDescription(themeMetaDescription);
        if (favicon != null) {
            theme.setFaviconContent(favicon);
            theme.setFaviconContentType(faviconType);
        }
        if (logoContent != null) {
            theme.setLogoContent(logoContent);
            theme.setLogoContentType(logoContentType);
        }
        return themeRepository.save(theme);
    }

    @Transactional
    public void delete(String id) {
        Theme theme = themeRepository.findById(id)
            .orElseThrow(() -> new IllegalArgumentException("Theme not found: " + id));
        if (theme.isBuiltIn()) throw new IllegalStateException("Cannot delete a built-in theme");
        if (theme.isActive()) throw new IllegalStateException("Cannot delete the active theme");
        themeRepository.delete(theme);
    }

    // ---- client theme variants -------------------------------------------------------------

    /**
     * The client's theme variant: the active base theme plus the client's brand. Created on first
     * use and regenerated when the brand (or the base theme) has changed. Empty when no
     * {@link ClientBrandProvider} is registered, the client has no brand, or no base theme is active.
     */
    @Transactional
    public Optional<Theme> variantFor(String clientRef) {
        ClientBrandProvider provider = brandProvider.getIfAvailable();
        if (provider == null || clientRef == null || clientRef.isBlank()) return Optional.empty();
        Optional<ClientBrand> brand = provider.brandFor(clientRef);
        if (brand.isEmpty()) return Optional.empty();
        return themeRepository.findByActiveTrue().map(base -> buildVariant(base, clientRef, brand.get(), false));
    }

    /** Forces a rebuild of a CLIENT variant, e.g. from the admin page. */
    @Transactional
    public Theme regenerate(String id) {
        Theme variant = themeRepository.findById(id)
            .orElseThrow(() -> new IllegalArgumentException("Theme not found: " + id));
        if (!variant.isClientVariant()) throw new IllegalStateException("Only client variants can be regenerated");
        ClientBrandProvider provider = brandProvider.getIfAvailable();
        ClientBrand brand = provider == null ? null : provider.brandFor(variant.getOwnerRef()).orElse(null);
        if (brand == null) throw new IllegalStateException("No brand is available for this client");
        Theme base = themeRepository.findByActiveTrue()
            .orElseThrow(() -> new IllegalStateException("No active base theme"));
        return buildVariant(base, variant.getOwnerRef(), brand, true);
    }

    private Theme buildVariant(Theme base, String clientRef, ClientBrand brand, boolean force) {
        String fingerprint = fingerprint(base, brand);
        Theme existing = themeRepository.findByKindAndOwnerRef(Theme.Kind.CLIENT, clientRef).orElse(null);
        if (!force && existing != null && fingerprint.equals(existing.getVersion())) return existing;

        Theme variant = existing != null ? existing : new Theme();
        variant.setId(existing != null ? existing.getId() : variantId(clientRef));
        variant.setKind(Theme.Kind.CLIENT);
        variant.setOwnerRef(clientRef);
        variant.setBaseThemeId(base.getId());
        variant.setName((brand.name() == null || brand.name().isBlank() ? "Client" : brand.name().trim()) + " (variant)");
        variant.setVersion(fingerprint);
        variant.setDescription("Generated from " + base.getName());
        variant.setActive(false);
        variant.setBuiltIn(false);
        variant.setCssContent(ThemeVariantBuilder.compose(base.getCssContent(), brand));
        variant.setGeneratedAt(Instant.now());
        return themeRepository.save(variant);
    }

    private static String variantId(String clientRef) {
        return "cv-" + sha256(clientRef).substring(0, 24);
    }

    private static String fingerprint(Theme base, ClientBrand brand) {
        StringBuilder sb = new StringBuilder()
            .append(base.getId()).append('|').append(base.getVersion()).append('|')
            .append(sha256(base.getCssContent() == null ? "" : base.getCssContent())).append('|')
            .append(brand.version()).append('|')
            .append(brand.headingFont()).append('|').append(brand.bodyFont()).append('|');
        brand.palette().forEach(s -> sb.append(s.hex()).append(':').append(s.role()).append(','));
        return sha256(sb.toString()).substring(0, 16);
    }

    private static String sha256(String in) {
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-256").digest(in.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(d);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
