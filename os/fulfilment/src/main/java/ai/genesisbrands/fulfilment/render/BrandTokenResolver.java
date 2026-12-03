package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Base64;
import java.util.Optional;

/**
 * Resolves a client's {@link BrandTokens} server-side, per call, from the core
 * {@link ClientBrandProvider} (the tenant implements it; core never reads a tenant model). A raster
 * logo stored in the app's blob storage ({@code /api/assets/<path>}) is inlined as a data URI, so
 * the render browser never fetches anything. Other logo URLs are ignored.
 */
@Service
public class BrandTokenResolver {

    private static final Logger log = LoggerFactory.getLogger(BrandTokenResolver.class);
    static final String ASSET_URL_PREFIX = "/api/assets/";
    private static final int MAX_LOGO_BYTES = 8 * 1024 * 1024;

    private final ObjectProvider<ClientBrandProvider> provider;
    private final BlobStorageService blobs;

    public BrandTokenResolver(ObjectProvider<ClientBrandProvider> provider, BlobStorageService blobs) {
        this.provider = provider;
        this.blobs = blobs;
    }

    /** The client's brand, or empty when the app has no provider or the client has no brand yet. */
    public Optional<BrandTokens> forClient(String clientRef) {
        if (clientRef == null || clientRef.isBlank()) return Optional.empty();
        ClientBrandProvider p = provider.getIfAvailable();
        if (p == null) return Optional.empty();
        Optional<ClientBrand> brand = p.brandFor(clientRef);
        return brand.map(this::tokens);
    }

    /** The client's raw brand (with its logo versions), or empty. */
    public Optional<ClientBrand> brand(String clientRef) {
        if (clientRef == null || clientRef.isBlank()) return Optional.empty();
        ClientBrandProvider p = provider.getIfAvailable();
        return p == null ? Optional.empty() : p.brandFor(clientRef);
    }

    /**
     * The client's brand with one logo version and colour way placed instead of the primary logo.
     * An unknown version or colour way falls back to the version's first file, then to the
     * primary logo.
     */
    public Optional<BrandTokens> forClient(String clientRef, String logoVersion, String colourway) {
        if (logoVersion == null || logoVersion.isBlank()) return forClient(clientRef);
        return brand(clientRef).map(b -> tokens(withLogo(b, logoVersion, colourway)));
    }

    static ClientBrand withLogo(ClientBrand b, String logoVersion, String colourway) {
        ClientBrand.LogoVersion v = b.logo(logoVersion);
        if (v == null || v.files().isEmpty()) return b;
        String url = colourway == null ? null : v.files().get(colourway);
        if (url == null) url = v.files().values().iterator().next();
        return new ClientBrand(b.name(), b.tagline(), b.palette(), b.headingFont(), b.bodyFont(), null, url,
            b.version(), b.logos());
    }

    BrandTokens tokens(ClientBrand brand) {
        BrandTokens t = BrandTokens.from(brand);
        if (t.logoSvg() != null || t.logoUrl() == null || !t.logoUrl().startsWith(ASSET_URL_PREFIX)) return t;
        String path = t.logoUrl().substring(ASSET_URL_PREFIX.length());
        if (path.contains("..")) return t;
        try {
            byte[] bytes = blobs.download(path);
            if (bytes == null || bytes.length == 0 || bytes.length > MAX_LOGO_BYTES) return t;
            return t.withLogoDataUri("data:" + mime(bytes) + ";base64," + Base64.getEncoder().encodeToString(bytes));
        } catch (Exception e) {
            log.warn("Could not load logo {} for layout: {}", path, e.getMessage());
            return t;
        }
    }

    static String mime(byte[] b) {
        if (b.length > 3 && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8) return "image/jpeg";
        if (b.length > 11 && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        return "image/png";
    }
}
