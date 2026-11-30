package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.ProductPhoto;
import ai.genesisbrands.fulfilment.ProductPhotoRepository;
import ai.genesisbrands.fulfilment.render.MockupCompositor;
import ai.genesisbrands.platform.OpenAiImageClient;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The product photos a template's mockups use, and the composites of a design onto them.
 * <p>
 * A template's own active photos win; otherwise its kind's shared ones. Only photos that are
 * {@code active}, ready and have a print area are ever offered. Generation goes through the
 * platform's image model ({@link OpenAiImageClient}) on a single background thread, so an admin
 * asking for a dozen photos does not hold a request open or flood the model's rate limit; every
 * generated photo starts inactive until an admin has checked it and placed its print area.
 */
@Service
public class ProductPhotoService {

    private static final Logger log = LoggerFactory.getLogger(ProductPhotoService.class);

    /** At most this many photos are shown per product. */
    public static final int MAX_SHOWN = 4;
    static final Duration STALE_GENERATION = Duration.ofMinutes(15);

    private final ProductPhotoRepository photos;
    private final BlobStorageService blobs;
    private final ObjectProvider<OpenAiImageClient> images;
    private final ObjectMapper json;
    private final ExecutorService generator = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "product-photo-generator");
        t.setDaemon(true);
        return t;
    });

    /** Decoded base photos, by key and version: decoding a 2-megapixel JPEG costs more than compositing. */
    private final Map<String, BufferedImage> decoded = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> e) {
            return size() > 8;
        }
    };

    public ProductPhotoService(ProductPhotoRepository photos, BlobStorageService blobs,
                               ObjectProvider<OpenAiImageClient> images, ObjectMapper json) {
        this.photos = photos;
        this.blobs = blobs;
        this.images = images;
        this.json = json;
    }

    @PreDestroy
    void stop() {
        generator.shutdownNow();
    }

    // ── What clients see ──

    /** The photos a template's mockups use, in order: its own, else its kind's. */
    public List<ProductPhoto> forTemplate(PrintTemplate t) {
        if (t == null || t.isDigitalOnly()) return List.of();
        List<ProductPhoto> own = usable(photos.findByTemplateIdAndActiveTrueOrderBySortOrderAscCreatedAtAsc(t.getId()));
        if (!own.isEmpty() || t.getAssetKind() == null) return own;
        return usable(photos.findByAssetKindAndTemplateIdIsNullAndActiveTrueOrderBySortOrderAscCreatedAtAsc(t.getAssetKind()));
    }

    /** True when the photo is one of the template's. */
    public boolean belongsTo(ProductPhoto p, PrintTemplate t) {
        return forTemplate(t).stream().anyMatch(x -> x.getId().equals(p.getId()));
    }

    private List<ProductPhoto> usable(List<ProductPhoto> list) {
        return list.stream().filter(ProductPhotoService::usable).limit(MAX_SHOWN).toList();
    }

    static boolean usable(ProductPhoto p) {
        return p.isActive() && ProductPhoto.READY.equals(p.getStatus()) && p.getImageKey() != null
            && p.getPrintAreaJson() != null && !p.getPrintAreaJson().isBlank();
    }

    public Optional<ProductPhoto> find(String id) {
        return photos.findById(id);
    }

    public byte[] image(ProductPhoto p) throws IOException {
        return blobs.download(p.getImageKey());
    }

    public static String mime(String imageKey) {
        String k = imageKey == null ? "" : imageKey.toLowerCase(java.util.Locale.ROOT);
        return k.endsWith(".jpg") || k.endsWith(".jpeg") ? "image/jpeg" : "image/png";
    }

    /** The design composited onto the photo, as a JPEG. */
    public byte[] composite(ProductPhoto p, byte[] designPng) throws IOException {
        BufferedImage base = base(p);
        BufferedImage design = MockupCompositor.read(designPng);
        BufferedImage out = MockupCompositor.composite(base, design, area(p), transform(p));
        return MockupCompositor.encode(out, "jpg");
    }

    private BufferedImage base(ProductPhoto p) throws IOException {
        String key = p.getId() + ":" + p.version();
        synchronized (decoded) {
            BufferedImage hit = decoded.get(key);
            if (hit != null) return hit;
        }
        BufferedImage img = MockupCompositor.read(image(p));
        synchronized (decoded) {
            decoded.put(key, img);
        }
        return img;
    }

    public MockupCompositor.Area area(ProductPhoto p) {
        try {
            Map<String, Object> m = json.readValue(p.getPrintAreaJson(), new TypeReference<>() {});
            return MockupCompositor.Area.from(m);
        } catch (Exception e) {
            throw new IllegalStateException("Photo " + p.getId() + " has an unreadable print area");
        }
    }

    public MockupCompositor.Transform transform(ProductPhoto p) {
        if (p.getTransformJson() == null || p.getTransformJson().isBlank()) return MockupCompositor.Transform.DEFAULT;
        try {
            return MockupCompositor.transform(json.readValue(p.getTransformJson(), new TypeReference<Map<String, Object>>() {}));
        } catch (Exception e) {
            return MockupCompositor.Transform.DEFAULT;
        }
    }

    // ── Generation ──

    public boolean canGenerate() {
        return images.getIfAvailable() != null;
    }

    /** Saves a GENERATING row and draws the photo in the background; the row becomes READY or FAILED. */
    public ProductPhoto generate(String assetKind, String templateId, String label, String prompt, int sortOrder) {
        OpenAiImageClient client = images.getIfAvailable();
        if (client == null) throw new IllegalStateException("No image model is configured");
        ProductPhoto p = new ProductPhoto();
        p.setAssetKind(assetKind);
        p.setTemplateId(templateId);
        p.setLabel(label);
        p.setPrompt(prompt);
        p.setSource("GENERATED");
        p.setStatus(ProductPhoto.GENERATING);
        p.setSortOrder(sortOrder);
        p.setActive(false);
        ProductPhoto saved = photos.save(p);
        String id = saved.getId();
        generator.submit(() -> draw(client, id));
        return saved;
    }

    private void draw(OpenAiImageClient client, String id) {
        ProductPhoto p = photos.findById(id).orElse(null);
        if (p == null) return;
        try {
            byte[] png = client.generate(new OpenAiImageClient.Request(p.getPrompt(), 1, "high", "1536x1024", "opaque")).get(0);
            BufferedImage img = MockupCompositor.read(png);
            byte[] jpg = MockupCompositor.encode(img, "jpg");
            String key = storageKey(p.getAssetKind(), p.getId(), "jpg");
            blobs.upload(key, jpg);
            ProductPhoto fresh = photos.findById(id).orElse(null);
            if (fresh == null) { // deleted while drawing
                blobs.delete(key);
                return;
            }
            fresh.setImageKey(key);
            fresh.setWidth(img.getWidth());
            fresh.setHeight(img.getHeight());
            if (fresh.getPrintAreaJson() == null) fresh.setPrintAreaJson(json.writeValueAsString(PhotoPrompts.guessArea(fresh.getAssetKind(), img.getWidth(), img.getHeight())));
            fresh.setStatus(ProductPhoto.READY);
            fresh.setError(null);
            photos.save(fresh);
        } catch (Exception e) {
            log.warn("Generating product photo {} failed: {}", id, e.toString());
            photos.findById(id).ifPresent(f -> {
                f.setStatus(ProductPhoto.FAILED);
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                f.setError(msg.length() > 480 ? msg.substring(0, 480) + "…" : msg);
                photos.save(f);
            });
        }
    }

    /** A GENERATING row older than the longest generation is from a restart: it will never finish. */
    public void failStaleGenerations() {
        Instant cutoff = Instant.now().minus(STALE_GENERATION);
        for (ProductPhoto p : photos.findByStatus(ProductPhoto.GENERATING)) {
            if (p.getCreatedAt() != null && p.getCreatedAt().isBefore(cutoff)) {
                p.setStatus(ProductPhoto.FAILED);
                p.setError("Generation was interrupted. Try again.");
                photos.save(p);
            }
        }
    }

    public static String storageKey(String assetKind, String id, String ext) {
        String kind = assetKind == null ? "other" : assetKind.replaceAll("[^A-Za-z0-9_-]", "");
        return "fulfilment/product-photos/" + kind + "/" + id + "." + ext;
    }
}
