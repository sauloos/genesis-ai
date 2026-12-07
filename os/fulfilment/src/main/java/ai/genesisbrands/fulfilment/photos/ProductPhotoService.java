package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.fulfilment.ClientSector;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductPhoto;
import ai.genesisbrands.fulfilment.ProductPhotoRepository;
import ai.genesisbrands.fulfilment.render.BookScene;
import ai.genesisbrands.fulfilment.render.CoverSheet;
import ai.genesisbrands.fulfilment.render.Cylinder;
import ai.genesisbrands.fulfilment.render.Decoration;
import ai.genesisbrands.fulfilment.render.EmbroideryLook;
import ai.genesisbrands.fulfilment.render.EngravingLook;
import ai.genesisbrands.fulfilment.render.MockupCompositor;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.render.ProductMask;
import ai.genesisbrands.platform.OpenAiImageClient;
import ai.genesisbrands.platform.print.CoverDimensions;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.awt.Color;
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

    /**
     * At most this many photos are shown per product. A hardcover book has four 3D scenes plus its
     * open spread, so four cut the open book off.
     */
    public static final int MAX_SHOWN = 6;
    static final Duration STALE_GENERATION = Duration.ofMinutes(15);

    private final ProductPhotoRepository photos;
    private final BlobStorageService blobs;
    private final ObjectProvider<OpenAiImageClient> images;
    private final ObjectMapper json;
    private final PrintTemplateRepository templates;
    private final ExecutorService generator = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "product-photo-generator");
        t.setDaemon(true);
        return t;
    });

    /**
     * Decoded base photos, masks and recoloured photos, by key and version: decoding a 2-megapixel
     * JPEG costs more than compositing. Finished mockups are cached per client asset, so this only
     * serves the first view of each.
     */
    private final Map<String, BufferedImage> decoded = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> e) {
            return size() > 12;
        }
    };

    public ProductPhotoService(ProductPhotoRepository photos, BlobStorageService blobs,
                               ObjectProvider<OpenAiImageClient> images, ObjectMapper json,
                               PrintTemplateRepository templates) {
        this.photos = photos;
        this.blobs = blobs;
        this.images = images;
        this.json = json;
        this.templates = templates;
    }

    @PreDestroy
    void stop() {
        generator.shutdownNow();
    }

    // ── What clients see ──

    /** The general photos a template's mockups use (no client, so no sector), in order: its own, else its kind's. */
    public List<ProductPhoto> forTemplate(PrintTemplate t) {
        return forTemplate(t, null);
    }

    /**
     * The photos a template's mockups use for a client, in order: its own, else its kind's; of
     * those, the client's own sector's first, then the general ones, never another sector's
     * ({@link #sectorFirst}).
     */
    public List<ProductPhoto> forTemplate(PrintTemplate t, String clientRef) {
        List<ProductPhoto> all = candidates(t);
        if (all.isEmpty()) return all;
        List<String> keys = sectorKeys(all);
        String sector = null;
        if (clientRef != null && !keys.isEmpty()) {
            try {
                sector = sectors.sectorOf(clientRef, keys).orElse(null);
            } catch (RuntimeException e) {
                log.warn("Could not read the sector of client {}: {}", clientRef, e.toString());
            }
        }
        return sectorFirst(all, sector, json).stream().limit(MAX_SHOWN).toList();
    }

    /**
     * The client's {@link #forTemplate(PrintTemplate, String) photos} with the one they picked to
     * show it on ({@code photoId}, a product's {@code showPhotoId}) first; an unknown id changes nothing.
     */
    public List<ProductPhoto> forTemplate(PrintTemplate t, String clientRef, String photoId) {
        List<ProductPhoto> list = forTemplate(t, clientRef);
        if (photoId == null || photoId.isBlank()) return list;
        List<ProductPhoto> out = new java.util.ArrayList<>(list);
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i).getId().equals(photoId)) {
                out.add(0, out.remove(i));
                break;
            }
        }
        return out;
    }

    /** A photo the drawer offers in "Show it on…": its id, the name it shows on, and whether it is the client's sector's. */
    public record PhotoChoice(String photoId, String showsOn, boolean forSector) {}

    /** The client's photos that have a "shows on" name, in their order; fewer than two means no choice to make. */
    public List<PhotoChoice> choices(PrintTemplate t, String clientRef) {
        return forTemplate(t, clientRef).stream()
            .filter(p -> p.getShowsOn() != null && !p.getShowsOn().isBlank())
            .map(p -> new PhotoChoice(p.getId(), p.getShowsOn().strip(), !tags(p, json).isEmpty()))
            .toList();
    }

    /**
     * Orders photos for a client in {@code sector} (null: none known): that sector's first, then the
     * general (untagged) ones; other sectors' are left out. When that leaves nothing, every photo, so
     * a product never loses its pictures. Keeps the given order within each group.
     */
    static List<ProductPhoto> sectorFirst(List<ProductPhoto> all, String sector, ObjectMapper json) {
        List<ProductPhoto> mine = new java.util.ArrayList<>();
        List<ProductPhoto> general = new java.util.ArrayList<>();
        for (ProductPhoto p : all) {
            List<String> tags = tags(p, json);
            if (tags.isEmpty()) general.add(p);
            else if (sector != null && tags.contains(sector)) mine.add(p);
        }
        mine.addAll(general);
        return mine.isEmpty() ? all : mine;
    }

    /** The photo's sector keys, lower case; empty for a general photo. */
    public static List<String> tags(ProductPhoto p, ObjectMapper json) {
        String raw = p.getSectorTagsJson();
        if (raw == null || raw.isBlank()) return List.of();
        try {
            return json.readValue(raw, new TypeReference<List<String>>() {}).stream()
                .filter(s -> s != null && !s.isBlank())
                .map(s -> s.strip().toLowerCase(java.util.Locale.ROOT)).distinct().toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private List<String> sectorKeys(List<ProductPhoto> list) {
        java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
        list.forEach(p -> keys.addAll(tags(p, json)));
        return List.copyOf(keys);
    }

    /** Every usable photo of the template, whatever its sector: its own, else its kind's. */
    private List<ProductPhoto> candidates(PrintTemplate t) {
        if (t == null || t.isDigitalOnly()) return List.of();
        List<ProductPhoto> own = usable(photos.findByTemplateIdAndActiveTrueOrderBySortOrderAscCreatedAtAsc(t.getId()));
        if (!own.isEmpty() || t.getAssetKind() == null) return own;
        return usable(photos.findByAssetKindAndTemplateIdIsNullAndActiveTrueOrderBySortOrderAscCreatedAtAsc(t.getAssetKind()));
    }

    /** True when the photo is one of the template's (of any sector). */
    public boolean belongsTo(ProductPhoto p, PrintTemplate t) {
        return candidates(t).stream().anyMatch(x -> x.getId().equals(p.getId()));
    }

    private ClientSector sectors = ClientSector.NONE;

    /** The tenant's {@link ClientSector}, when it has one. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setClientSector(ClientSector sectors) {
        this.sectors = sectors == null ? ClientSector.NONE : sectors;
    }

    private List<ProductPhoto> usable(List<ProductPhoto> list) {
        return list.stream().filter(ProductPhotoService::usable).toList();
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
        return composite(p, designPng, null);
    }

    /**
     * The design composited onto the photo with the product in {@code colour} (a hex such as
     * {@code #1d2a44}); null, or a photo without a mask, shows it as photographed. On a dark product a
     * multiplied design would vanish, so it is laid on normally there.
     */
    public byte[] composite(ProductPhoto p, byte[] designPng, String colour) throws IOException {
        return composite(p, designPng, colour, area(p), transform(p), Decoration.PRINT);
    }

    /** As above, showing the design as {@code decoration} delivers it (stitched or engraved). */
    public byte[] composite(ProductPhoto p, byte[] designPng, String colour, Decoration decoration) throws IOException {
        return composite(p, designPng, colour, area(p), transform(p), decoration);
    }

    /**
     * As above with a print area and settings that are not saved yet (the admin preview). Embroidery
     * is opaque thread on top of the fabric, so it is always laid on normally at full opacity.
     */
    public byte[] composite(ProductPhoto p, byte[] designPng, String colour,
                            MockupCompositor.Area area, MockupCompositor.Transform transform,
                            Decoration decoration) throws IOException {
        return composite(p, designPng, colour, area, transform, decoration, null, 0);
    }

    /** As above for a wrap ({@code cylinder}, may be null): the side seen at {@code turn} degrees. */
    public byte[] composite(ProductPhoto p, byte[] designPng, String colour, Decoration decoration,
                            Cylinder cylinder, int turn) throws IOException {
        return composite(p, designPng, colour, area(p), transform(p), decoration, cylinder, turn);
    }

    /**
     * The full form. A wrap is cut to the side the photo sees before anything else, so stitching
     * or engraving looks are made at the size they show.
     */
    public byte[] composite(ProductPhoto p, byte[] designPng, String colour,
                            MockupCompositor.Area area, MockupCompositor.Transform transform,
                            Decoration decoration, Cylinder cylinder, int turn) throws IOException {
        return MockupCompositor.encode(compositeImage(p, designPng, colour, area, transform, decoration, cylinder, turn), "jpg");
    }

    /**
     * A closed book from its printed cover: {@code face} (the cover as it shows on the book) on the
     * print area, and {@code spine} (the spine with its hinge) stretched over the photo's spine
     * strip when the photo has one ({@code printArea.spine}). Both come from the cover file that
     * prints, so the picture shows the board edge and spine as they will be made.
     */
    public byte[] compositeBook(ProductPhoto p, byte[] facePng, BufferedImage spine) throws IOException {
        return MockupCompositor.encode(book(base(p), MockupCompositor.read(facePng), spine, area(p), spineArea(p)), "jpg");
    }

    /**
     * The closed book itself: the cover file is true to size, so the face always fills its area
     * corner to corner (never fitted inside it, which leaves bare board showing), and face and
     * strip take the photo's own light so the cover sits in the picture instead of on it.
     */
    public static BufferedImage book(BufferedImage photo, BufferedImage face, BufferedImage spine,
                                     MockupCompositor.Area area, MockupCompositor.Area spineArea) {
        MockupCompositor.Transform lit = new MockupCompositor.Transform(MockupCompositor.FILL, 0, 1, MockupCompositor.LIGHT);
        MockupCompositor.Light light = new MockupCompositor.Light(photo, MockupCompositor.lightLevel(photo, area));
        BufferedImage out = photo;
        // The strip goes first and runs a little under the face, so their soft edges leave no seam.
        if (spineArea != null && spine != null) {
            out = MockupCompositor.composite(out, spine, underFace(spineArea, area), lit, null, false, light);
        }
        return MockupCompositor.composite(out, face, area, lit, null, false, light);
    }

    /** The strip with its edge on the face's side moved 2 px under the face. */
    static MockupCompositor.Area underFace(MockupCompositor.Area strip, MockupCompositor.Area face) {
        double[] c = strip.corners().clone();
        double d = strip.x() + strip.w() / 2 < face.x() + face.w() / 2 ? 2 : -2;
        int[] side = d > 0 ? new int[]{2, 4} : new int[]{0, 6}; // TR, BR or TL, BL x
        for (int i : side) c[i] += d;
        double[] b = MockupCompositor.Area.bounds(c, null);
        return new MockupCompositor.Area(b[0], b[1], b[2], b[3], c);
    }

    /** The spine art stretched over the spine strip, corner to corner; the image as it was without either. */
    public static BufferedImage withSpine(BufferedImage photo, MockupCompositor.Area spineArea, BufferedImage spine,
                                          MockupCompositor.Transform tr) {
        if (spineArea == null || spine == null) return photo;
        MockupCompositor.Transform t = tr == null ? MockupCompositor.Transform.DEFAULT : tr;
        return MockupCompositor.composite(photo, spine, spineArea,
            new MockupCompositor.Transform(MockupCompositor.FILL, 0, t.opacity(), t.blend()), null, false);
    }

    /** The photo's spine strip, the four corners under {@code spine} in its print area; null when it has none. */
    public MockupCompositor.Area spineArea(ProductPhoto p) {
        if (p.getPrintAreaJson() == null) return null;
        try {
            return spineArea(json.readValue(p.getPrintAreaJson(), new TypeReference<Map<String, Object>>() {}));
        } catch (Exception e) {
            return null;
        }
    }

    /** As above from a print area map. */
    public static MockupCompositor.Area spineArea(Map<?, ?> printArea) {
        if (printArea == null || !(printArea.get("spine") instanceof Map<?, ?> m)) return null;
        MockupCompositor.Area a = MockupCompositor.Area.from(m);
        return a.quad() ? a : null;
    }

    private BufferedImage compositeImage(ProductPhoto p, byte[] designPng, String colour,
                                         MockupCompositor.Area area, MockupCompositor.Transform transform,
                                         Decoration decoration, Cylinder cylinder, int turn) throws IOException {
        Color c = recolourable(p) ? parseHex(colour) : null;
        BufferedImage base = c == null ? base(p) : recoloured(p, c);
        BufferedImage design = MockupCompositor.read(designPng);
        if (cylinder != null) design = cylinder.face(design, turn);
        MockupCompositor.Transform tr = transform;
        if (decoration != null && decoration.embroidery()) {
            design = EmbroideryLook.apply(design, decoration.threads());
            tr = tr.with(1.0, "normal");
        } else if (decoration != null && decoration.engraving()) {
            design = EngravingLook.apply(design, EngravingLook.tone(decoration.tone()));
            tr = tr.with(1.0, "normal");
        } else if (c != null && "multiply".equalsIgnoreCase(tr.blend()) && ProductMask.luminance(c) < DARK) {
            tr = tr.with(tr.opacity(), "normal");
        }
        // An all-over print is clipped to the product's mask; a round product clips the design round.
        BufferedImage mask = tr.wrap() && recolourable(p) ? mask(p) : null;
        return MockupCompositor.composite(base, design, area, tr, mask, round(p));
    }

    /** True when the photo's own template is cut round ({@code printSpec.shape: circle}). */
    public boolean round(ProductPhoto p) {
        if (p.getTemplateId() == null) return false;
        try {
            return templates.findById(p.getTemplateId())
                .map(t -> t.getPrintSpecJson() != null && PrintSpec.parse(t.getPrintSpecJson(), json).circle())
                .orElse(false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Below this relative luminance a product counts as dark: a multiplied design would not show. */
    static final double DARK = 0.18;

    public static boolean recolourable(ProductPhoto p) {
        return p.getMaskKey() != null && !p.getMaskKey().isBlank();
    }

    /** {@code #rrggbb} (or {@code rrggbb}) as a colour; null when it is not one. */
    public static Color parseHex(String hex) {
        if (hex == null) return null;
        String h = hex.trim();
        if (h.startsWith("#")) h = h.substring(1);
        if (!h.matches("[0-9a-fA-F]{6}")) return null;
        return new Color(Integer.parseInt(h, 16));
    }

    /**
     * The plain product photo in a colour (a catalogue photo while the client picks one), as a JPEG;
     * null when the photo cannot be recoloured or the colour is not a hex, so the caller serves the original.
     */
    public byte[] recolouredPhoto(ProductPhoto p, String hex) throws IOException {
        Color c = recolourable(p) ? parseHex(hex) : null;
        if (c == null) return null;
        // Saved once per photo version and colour: the first request makes it, every later one reuses it.
        String key = colourKey(p, c);
        try {
            return blobs.download(key);
        } catch (IOException | RuntimeException miss) {
            byte[] jpg = MockupCompositor.encode(recoloured(p, c), "jpg");
            try {
                blobs.upload(key, jpg);
            } catch (IOException | RuntimeException e) {
                log.debug("Colour photo {} not saved: {}", key, e.toString());
            }
            return jpg;
        }
    }

    /** Where a photo in one colour is saved; a new mask or photo changes the version, so the key too. */
    /** Bumped when {@code ProductMask.recolour} changes, so saved colour photos are made again. */
    static final String RECOLOUR_VERSION = "2";

    static String colourKey(ProductPhoto p, Color c) {
        return storageKey(p.getAssetKind(), p.getId() + "-colour" + RECOLOUR_VERSION + "-" + p.version() + "-"
            + String.format("%06x", c.getRGB() & 0xFFFFFF), "jpg");
    }

    /**
     * Makes and saves the photo in every colour its products are sold in, in the background, so
     * clients never wait for a repaint. Runs when a mask is saved; a colour added later is made on
     * its first view instead.
     */
    public void prepareColours(ProductPhoto p) {
        if (!recolourable(p)) return;
        String id = p.getId();
        generator.submit(() -> {
            ProductPhoto fresh = photos.findById(id).orElse(null);
            if (fresh == null || !recolourable(fresh)) return;
            List<PrintTemplate> owners = fresh.getTemplateId() != null
                ? templates.findById(fresh.getTemplateId()).map(List::of).orElse(List.of())
                : fresh.getAssetKind() == null ? List.of() : templates.findByAssetKindAndActiveTrue(fresh.getAssetKind());
            java.util.Set<String> hexes = new java.util.LinkedHashSet<>();
            for (PrintTemplate t : owners) {
                MockupColours.of(t.getOptionsSchemaJson(), Optional.empty()).forEach(s -> hexes.add(s.hex()));
            }
            int made = 0;
            for (String hex : hexes) {
                try {
                    if (recolouredPhoto(fresh, hex) != null) made++;
                } catch (Exception e) {
                    log.info("Colour {} of photo {} not prepared: {}", hex, id, e.toString());
                }
            }
            log.info("Prepared photo {} in {} colours", id, made);
        });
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

    private BufferedImage recoloured(ProductPhoto p, Color c) throws IOException {
        String key = p.getId() + ":" + p.version() + ":" + Integer.toHexString(c.getRGB());
        synchronized (decoded) {
            BufferedImage hit = decoded.get(key);
            if (hit != null) return hit;
        }
        BufferedImage img = ProductMask.recolour(base(p), mask(p), c);
        synchronized (decoded) {
            decoded.put(key, img);
        }
        return img;
    }

    /** The photo's product mask as a grey image the photo's size. */
    public BufferedImage mask(ProductPhoto p) throws IOException {
        String key = p.getId() + ":" + p.version() + ":mask";
        synchronized (decoded) {
            BufferedImage hit = decoded.get(key);
            if (hit != null) return hit;
        }
        BufferedImage base = base(p);
        BufferedImage m = ProductMask.normalise(MockupCompositor.read(blobs.download(p.getMaskKey())),
            base.getWidth(), base.getHeight());
        synchronized (decoded) {
            decoded.put(key, m);
        }
        return m;
    }

    // ── Book scenes ──

    /** What a scene photo keeps besides its white plate ({@link ProductPhoto#getSceneJson()}). */
    public record SceneMeta(String darkKey, String uvKey, double gain, CoverDimensions cover) {}

    /**
     * Decoded scene plates, by photo and version. Plates are 16-bit, so a scene is tens of MB
     * decoded: only the last few are kept.
     */
    private final Map<String, BookScene> scenes = new LinkedHashMap<>(4, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, BookScene> e) {
            return size() > 3;
        }
    };

    /** True when the photo is a 3D book scene a cover file is laid on. */
    public static boolean isScene(ProductPhoto p) {
        return p != null && p.getSceneJson() != null && !p.getSceneJson().isBlank();
    }

    public Optional<SceneMeta> sceneMeta(ProductPhoto p) {
        if (!isScene(p)) return Optional.empty();
        try {
            return Optional.of(json.readValue(p.getSceneJson(), SceneMeta.class));
        } catch (Exception e) {
            log.warn("Photo {} has an unreadable scene: {}", p.getId(), e.toString());
            return Optional.empty();
        }
    }

    /** The scene's plates, decoded; empty when the photo is not a scene. */
    public Optional<BookScene> scene(ProductPhoto p) throws IOException {
        SceneMeta m = sceneMeta(p).orElse(null);
        if (m == null) return Optional.empty();
        String key = p.getId() + ":" + p.version();
        synchronized (scenes) {
            BookScene hit = scenes.get(key);
            if (hit != null) return Optional.of(hit);
        }
        BookScene s = new BookScene(MockupCompositor.read(image(p)), MockupCompositor.read(blobs.download(m.darkKey())),
            MockupCompositor.read(blobs.download(m.uvKey())), m.cover(), m.gain());
        synchronized (scenes) {
            scenes.put(key, s);
        }
        return Optional.of(s);
    }

    /** The scene with {@code sheet} as the book's cover (JPEG). */
    public byte[] compositeScene(ProductPhoto p, CoverSheet sheet) throws IOException {
        BookScene s = scene(p).orElseThrow(() -> new IllegalStateException("Photo " + p.getId() + " is not a book scene"));
        return MockupCompositor.encode(s.composite(sheet), "jpg");
    }

    private final Map<String, byte[]> blankScenes = new LinkedHashMap<>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> e) {
            return size() > 16;
        }
    };

    /**
     * The scene as a catalogue photo: the book with a plain white cover, in the scene's own light
     * and at its gain (the white plate alone is rendered dim). JPEG.
     */
    public byte[] blankScene(ProductPhoto p) throws IOException {
        String key = p.getId() + ":" + p.version();
        synchronized (blankScenes) {
            byte[] hit = blankScenes.get(key);
            if (hit != null) return hit;
        }
        BookScene s = scene(p).orElseThrow(() -> new IllegalStateException("Photo " + p.getId() + " is not a book scene"));
        BufferedImage white = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        white.setRGB(0, 0, 0xffffff);
        byte[] jpg = MockupCompositor.encode(s.composite(new CoverSheet(white, 1 / s.dims().widthMm(), s.dims(), true)), "jpg");
        synchronized (blankScenes) {
            blankScenes.put(key, jpg);
        }
        return jpg;
    }

    /**
     * Saves a 3D book scene as a new photo of {@code kind} (inactive until an admin turns it on):
     * its white plate is the photo, its print area the box the cover covers.
     */
    public ProductPhoto saveScene(String kind, String templateId, String label, byte[] white, byte[] dark, byte[] uv,
                                  CoverDimensions cover, double gain, int sortOrder) throws IOException {
        BookScene s = new BookScene(MockupCompositor.read(white), MockupCompositor.read(dark), MockupCompositor.read(uv),
            cover, gain);
        int[] box = BookScene.coverBounds(s.uv());
        if (box == null) throw new IllegalArgumentException("The uv plate shows no cover. Render it with the cover's uv emission.");
        ProductPhoto p = new ProductPhoto();
        p.setAssetKind(kind);
        p.setTemplateId(templateId);
        p.setLabel(label);
        p.setSource("SCENE");
        p.setStatus(ProductPhoto.READY);
        p.setWidth(s.white().getWidth());
        p.setHeight(s.white().getHeight());
        p.setSortOrder(sortOrder);
        p.setActive(false);
        p.setPrintAreaJson(json.writeValueAsString(Map.of("x", box[0], "y", box[1], "w", box[2], "h", box[3])));
        p = photos.save(p);
        String whiteKey = storageKey(kind, p.getId(), "png");
        String darkKey = storageKey(kind, p.getId() + "-dark", "png");
        String uvKey = storageKey(kind, p.getId() + "-uv", "png");
        blobs.upload(whiteKey, white);
        blobs.upload(darkKey, dark);
        blobs.upload(uvKey, uv);
        p.setImageKey(whiteKey);
        p.setSceneJson(json.writeValueAsString(new SceneMeta(darkKey, uvKey, s.gain(), cover)));
        return photos.save(p);
    }

    /** Removes a scene photo's dark and uv plates from storage (the photo's own image is the caller's). */
    public void deleteScenePlates(ProductPhoto p) {
        sceneMeta(p).ifPresent(m -> {
            deleteQuietly(m.darkKey());
            deleteQuietly(m.uvKey());
        });
    }

    // ── Masks ──

    /** Stores {@code mask} (the photo's size) as the photo's product mask, replacing any before. */
    public ProductPhoto saveMask(ProductPhoto p, BufferedImage mask) throws IOException {
        double cover = ProductMask.coverage(mask);
        if (cover < 0.01) throw new IllegalArgumentException("That selection is almost empty. Click on the product itself.");
        if (cover > 0.97) throw new IllegalArgumentException("That selection covers the whole photo. Lower the tolerance and try again.");
        String key = storageKey(p.getAssetKind(), p.getId() + "-mask-" + System.currentTimeMillis(), "png");
        blobs.upload(key, MockupCompositor.encode(mask, "png"));
        String old = p.getMaskKey();
        p.setMaskKey(key);
        p.setMaskStatus(null);
        ProductPhoto saved = photos.save(p);
        if (old != null) deleteQuietly(old);
        prepareColours(saved);
        return saved;
    }

    /** Selects the product by growing from a point; {@code add} merges it into the current mask. */
    public ProductPhoto maskFromPoint(ProductPhoto p, int x, int y, double tolerance, boolean add) throws IOException {
        BufferedImage base = base(p);
        BufferedImage m = ProductMask.fromPoint(base, x, y, tolerance);
        if (add && recolourable(p)) m = ProductMask.union(mask(p), m);
        return saveMask(p, m);
    }

    public ProductPhoto clearMask(ProductPhoto p) {
        String old = p.getMaskKey();
        p.setMaskKey(null);
        p.setMaskStatus(null);
        ProductPhoto saved = photos.save(p);
        if (old != null) deleteQuietly(old);
        return saved;
    }

    /**
     * Asks the image model to repaint the product magenta, in the background; the mask is where the
     * copy turned magenta. One image edit: roughly the cost of one generated photo.
     */
    public ProductPhoto maskWithModel(ProductPhoto p) {
        OpenAiImageClient client = images.getIfAvailable();
        if (client == null) throw new IllegalStateException("No image model is configured");
        p.setMaskStatus(ProductPhoto.GENERATING);
        p.setError(null);
        ProductPhoto saved = photos.save(p);
        String id = saved.getId();
        generator.submit(() -> findProduct(client, id));
        return saved;
    }

    static final String MASK_PROMPT = "Repaint ONLY the product (the garment, cap, mug, bag or other item being sold) "
        + "in one flat, solid, pure magenta colour (#FF00FF) with no shading, texture, print or highlights. "
        + "Keep everything else exactly as it is: the background, the person, hands, props, shadows and framing. "
        + "Do not move, resize or crop anything.";

    private void findProduct(OpenAiImageClient client, String id) {
        ProductPhoto p = photos.findById(id).orElse(null);
        if (p == null) return;
        try {
            BufferedImage base = base(p);
            String size = base.getWidth() > base.getHeight() * 1.2 ? "1536x1024"
                : base.getHeight() > base.getWidth() * 1.2 ? "1024x1536" : "1024x1024";
            byte[] marked = client.edit(MockupCompositor.encode(base, "png"),
                new OpenAiImageClient.Request(MASK_PROMPT, 1, "medium", size, "opaque")).get(0);
            BufferedImage mask = ProductMask.fromMarkedCopy(base, MockupCompositor.read(marked));
            ProductPhoto fresh = photos.findById(id).orElse(null);
            if (fresh == null) return;
            saveMask(fresh, mask);
        } catch (Exception e) {
            log.warn("Finding the product in photo {} failed: {}", id, e.toString());
            photos.findById(id).ifPresent(f -> {
                f.setMaskStatus(ProductPhoto.FAILED);
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                f.setError(msg.length() > 480 ? msg.substring(0, 480) + "…" : msg);
                photos.save(f);
            });
        }
    }

    /**
     * Asks the vision model where the design goes on this photo, in the background; the print area
     * is replaced when it answers. One vision call: a fraction of a cent.
     */
    public ProductPhoto placeWithModel(ProductPhoto p) {
        OpenAiImageClient client = images.getIfAvailable();
        if (client == null) throw new IllegalStateException("No vision model is configured");
        p.setPlaceStatus(ProductPhoto.GENERATING);
        p.setError(null);
        ProductPhoto saved = photos.save(p);
        String id = saved.getId();
        generator.submit(() -> findArea(client, id));
        return saved;
    }

    /** What the partner really decorates on a per-template photo's product; null for a shared photo. */
    private PrintAreaFinder.RealArea realArea(ProductPhoto p) {
        if (p.getTemplateId() == null) return null;
        try {
            return templates.findById(p.getTemplateId())
                .map(t -> {
                    try {
                        return t.getPrintSpecJson() == null ? null : PrintAreaFinder.RealArea.of(json.readTree(t.getPrintSpecJson()));
                    } catch (IOException e) {
                        return null;
                    }
                }).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void findArea(OpenAiImageClient client, String id) {
        ProductPhoto p = photos.findById(id).orElse(null);
        if (p == null) return;
        try {
            BufferedImage base = base(p);
            PrintAreaFinder.Sent sent = PrintAreaFinder.shrink(base);
            BufferedImage img = sent.image();
            PrintAreaFinder.RealArea real = realArea(p);
            Map<String, Object> area;
            if (PrintAreaFinder.byLandmarks(p.getAssetKind())) {
                JsonNode answer = client.askAboutImage(PrintAreaFinder.capPrompt(p.getLabel(), img.getWidth(), img.getHeight()),
                    MockupCompositor.encode(img, "jpg"), "image/jpeg", "cap_landmarks", PrintAreaFinder.capSchema());
                area = PrintAreaFinder.capArea(answer, sent.scale(), base.getWidth(), base.getHeight(), real);
            } else {
                JsonNode answer = client.askAboutImage(
                    PrintAreaFinder.prompt(p.getAssetKind(), p.getLabel(), img.getWidth(), img.getHeight(), real),
                    MockupCompositor.encode(img, "jpg"), "image/jpeg", "print_area", PrintAreaFinder.schema());
                area = PrintAreaFinder.toArea(answer, sent.scale(), base.getWidth(), base.getHeight());
            }
            ProductPhoto fresh = photos.findById(id).orElse(null);
            if (fresh == null) return;
            fresh.setPrintAreaJson(json.writeValueAsString(area));
            fresh.setPlaceStatus(null);
            fresh.setError(null);
            photos.save(fresh);
        } catch (Exception e) {
            log.warn("Finding the print area in photo {} failed: {}", id, e.toString());
            photos.findById(id).ifPresent(f -> {
                f.setPlaceStatus(ProductPhoto.FAILED);
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                f.setError(msg.length() > 480 ? msg.substring(0, 480) + "…" : msg);
                photos.save(f);
            });
        }
    }

    private void deleteQuietly(String key) {
        try {
            blobs.delete(key);
        } catch (RuntimeException e) {
            log.debug("Could not delete old mask {}: {}", key, e.toString());
        }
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
        drawPhoto(client, id);
        // A freshly drawn photo gets its print area from the vision model straight away.
        photos.findById(id).filter(f -> ProductPhoto.GENERATING.equals(f.getPlaceStatus()))
            .ifPresent(f -> findArea(client, id));
    }

    private void drawPhoto(OpenAiImageClient client, String id) {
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
            fresh.setPlaceStatus(ProductPhoto.GENERATING);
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
        for (ProductPhoto p : photos.findByMaskStatus(ProductPhoto.GENERATING)) {
            if (p.getUpdatedAt() != null && p.getUpdatedAt().isBefore(cutoff)) {
                p.setMaskStatus(ProductPhoto.FAILED);
                p.setError("Finding the product was interrupted. Try again.");
                photos.save(p);
            }
        }
        for (ProductPhoto p : photos.findByPlaceStatus(ProductPhoto.GENERATING)) {
            if (p.getUpdatedAt() != null && p.getUpdatedAt().isBefore(cutoff)) {
                p.setPlaceStatus(ProductPhoto.FAILED);
                p.setError("Placing the print area was interrupted. Try again.");
                photos.save(p);
            }
        }
    }

    public static String storageKey(String assetKind, String id, String ext) {
        String kind = assetKind == null ? "other" : assetKind.replaceAll("[^A-Za-z0-9_-]", "");
        return "fulfilment/product-photos/" + kind + "/" + id + "." + ext;
    }
}
