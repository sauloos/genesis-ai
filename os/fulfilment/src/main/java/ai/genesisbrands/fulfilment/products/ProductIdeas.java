package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductPhoto;
import ai.genesisbrands.fulfilment.photos.ProductPhotoService;
import ai.genesisbrands.fulfilment.render.Cylinder;
import ai.genesisbrands.fulfilment.render.Decoration;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * "Ideas for your brand": the client's logo laid on the photos of catalogue products they have no
 * product for yet. A preview only, made by the photo compositor (no AI, nothing stored for the
 * client). Only a raster logo kept in the app's blob storage ({@code /api/assets/...}) can be laid
 * on; without one there are no ideas.
 */
@Service
public class ProductIdeas {

    private static final Logger log = LoggerFactory.getLogger(ProductIdeas.class);
    static final String ASSET_URL_PREFIX = "/api/assets/";
    static final int MAX_IDEAS = 10;
    private static final int MAX_LOGO_BYTES = 8 * 1024 * 1024;
    private static final int CACHE_SIZE = 240;

    private final PrintTemplateRepository templates;
    private final ProductPhotoService photos;
    private final ProductService products;
    private final ObjectProvider<ClientBrandProvider> brands;
    private final BlobStorageService blobs;
    private final ObjectMapper json = new ObjectMapper();
    /** Composited previews keyed by logo, photo version and template: the same for every view. */
    private final Map<String, byte[]> cache = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) {
            return size() > CACHE_SIZE;
        }
    });

    public ProductIdeas(PrintTemplateRepository templates, ProductPhotoService photos, ProductService products,
                        ObjectProvider<ClientBrandProvider> brands, BlobStorageService blobs) {
        this.templates = templates;
        this.photos = photos;
        this.products = products;
        this.brands = brands;
        this.blobs = blobs;
    }

    public record Idea(String templateId, String name, String category, String imageUrl) {}

    /** Up to {@link #MAX_IDEAS} printable products with a photo that the client has no live product for. */
    public List<Idea> ideas(String clientRef) {
        if (logoPath(clientRef).isEmpty()) return List.of();
        Set<String> have = new HashSet<>();
        products.list(clientRef, false).forEach(p -> have.add(p.templateId()));
        Set<String> kinds = new HashSet<>();
        List<Idea> out = new ArrayList<>();
        for (PrintTemplate t : templates.findByActiveTrueOrderByCategoryAscNameAsc()) {
            if (t.isDigitalOnly() || have.contains(t.getId())) continue;
            // A product printed from a finished file (a book) is not a logo on a photo.
            if (ai.genesisbrands.fulfilment.templates.AcceptedKinds.printsAsIs(t)) continue;
            // One idea per kind of product, so the row is varied (not five business cards).
            if (t.getAssetKind() != null && !kinds.add(t.getAssetKind())) continue;
            List<ProductPhoto> shots = photos.forTemplate(t, clientRef);
            if (shots.isEmpty()) continue;
            ProductPhoto p = shots.get(0);
            out.add(new Idea(t.getId(), t.getName(), t.getCategory(),
                "/api/client/products/ideas/" + t.getId() + "/" + p.getId() + "?v=" + p.version()));
            if (out.size() >= MAX_IDEAS) break;
        }
        return out;
    }

    /** The logo on the photo, as a JPEG; empty when the template, photo or logo is not there. */
    public Optional<byte[]> image(String clientRef, String templateId, String photoId) {
        Optional<String> logo = logoPath(clientRef);
        if (logo.isEmpty()) return Optional.empty();
        PrintTemplate t = templates.findById(templateId).filter(x -> x.isActive() && !x.isDigitalOnly()).orElse(null);
        if (t == null) return Optional.empty();
        ProductPhoto p = photos.find(photoId).filter(x -> photos.belongsTo(x, t)).orElse(null);
        if (p == null) return Optional.empty();
        String key = logo.get() + "|" + p.getId() + "|" + p.version() + "|" + t.getId();
        byte[] hit = cache.get(key);
        if (hit != null) return Optional.of(hit);
        try {
            byte[] png = blobs.download(logo.get());
            if (png == null || png.length == 0 || png.length > MAX_LOGO_BYTES) return Optional.empty();
            Cylinder cyl = t.getPrintSpecJson() == null ? null : Cylinder.of(PrintSpec.parse(t.getPrintSpecJson(), json));
            byte[] jpg = photos.composite(p, png, null, Decoration.of(t.getPrintSpecJson()), cyl, cyl == null ? 0 : Cylinder.view(null));
            cache.put(key, jpg);
            return Optional.of(jpg);
        } catch (IOException | RuntimeException e) {
            log.warn("Could not make the idea {} for template {}: {}", photoId, templateId, e.getMessage());
            return Optional.empty();
        }
    }

    /** The blob path of the client's raster logo, when it has one the compositor can read. */
    Optional<String> logoPath(String clientRef) {
        ClientBrandProvider p = brands.getIfAvailable();
        if (p == null || clientRef == null) return Optional.empty();
        try {
            return p.brandFor(clientRef).map(ClientBrand::logoUrl)
                .filter(u -> u.startsWith(ASSET_URL_PREFIX))
                .map(u -> u.substring(ASSET_URL_PREFIX.length()))
                .map(u -> u.contains("?") ? u.substring(0, u.indexOf('?')) : u)
                .filter(u -> !u.isBlank() && !u.contains(".."));
        } catch (RuntimeException e) {
            log.warn("Could not read the brand for ideas: {}", e.getMessage());
            return Optional.empty();
        }
    }
}
