package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductPhoto;
import ai.genesisbrands.fulfilment.ProductPhotoRepository;
import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import ai.genesisbrands.fulfilment.render.CoverSheet;
import ai.genesisbrands.fulfilment.render.Cylinder;
import ai.genesisbrands.fulfilment.render.Decoration;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.render.MockupCompositor;
import ai.genesisbrands.platform.print.CoverDimensions;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Admin API for blank product photos, under {@code /api/admin/fulfilment/product-photos}.
 * <ul>
 *   <li>{@code GET /kinds}: every printable product type (from print templates), with its photo
 *       counts and templates.</li>
 *   <li>{@code GET ?kind=}: the kind's photos, shared and per-template.</li>
 *   <li>{@code GET /prompt?kind=&scene=}: the default prompt for a scene.</li>
 *   <li>{@code POST /upload} multipart ({@code kind}, {@code file}, optional {@code label},
 *       {@code templateId}): PNG or JPEG, long side at least {@value #MIN_LONG_SIDE}px.</li>
 *   <li>{@code POST /generate} {@code {kind, scene?, prompt?, label?, templateId?}}: 202; the photo
 *       is drawn in the background and starts inactive.</li>
 *   <li>{@code PUT /{id}}: label, templateId, printArea, transform, sortOrder, active.</li>
 *   <li>{@code POST /scene} multipart ({@code kind}, {@code white}, {@code dark}, {@code uv} PNG plates,
 *       the cover sizes {@code widthMm, heightMm, spineMm, wrapMm, hingeMm, faceInsetMm}, optional
 *       {@code gain}, {@code label}, {@code templateId}): a book scene rendered in 3D.</li>
 *   <li>{@code DELETE /{id}}, {@code GET /{id}/image}, {@code GET /{id}/preview?colour=} (a sample
 *       design composited onto the photo, the product recoloured when it has a mask).</li>
 *   <li>Product mask: {@code GET /{id}/mask}, {@code POST /{id}/mask/find} (image model, 202),
 *       {@code POST /{id}/mask/point {x, y, tolerance, add}} (free), {@code POST /{id}/mask/upload},
 *       {@code DELETE /{id}/mask}.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/admin/fulfilment/product-photos")
public class ProductPhotoAdminController {

    static final int MIN_LONG_SIDE = 1200;
    private static final long MAX_BYTES = 15L * 1024 * 1024;

    public record PhotoBody(String id, String assetKind, String templateId, String label, Integer width, Integer height,
                            JsonNode printArea, JsonNode transform, int sortOrder, boolean active, String source,
                            String prompt, String status, String error, String imageUrl, long version,
                            String maskUrl, String maskStatus, String placeStatus,
                            List<String> sectorTags, String showsOn) {}

    public record PointBody(Integer x, Integer y, Double tolerance, Boolean add) {}

    public record KindSummary(String kind, String label, int shared, int sharedActive, int generating,
                              List<Map<String, Object>> templates, boolean knownPrompts) {}

    public record GenerateBody(String kind, String scene, String prompt, String label, String templateId) {}

    public record UpdateBody(String label, String templateId, JsonNode printArea, JsonNode transform,
                             Integer sortOrder, Boolean active, List<String> sectorTags, String showsOn) {}

    private final ProductPhotoRepository photos;
    private final ProductPhotoService service;
    private final PrintTemplateRepository templates;
    private final BlobStorageService blobs;
    private final CommerceAdminGuard admin;
    private final ObjectMapper json = new ObjectMapper();

    public ProductPhotoAdminController(ProductPhotoRepository photos, ProductPhotoService service,
                                       PrintTemplateRepository templates, BlobStorageService blobs,
                                       CommerceAdminGuard admin) {
        this.photos = photos;
        this.service = service;
        this.templates = templates;
        this.blobs = blobs;
        this.admin = admin;
    }

    @GetMapping("/kinds")
    public Map<String, Object> kinds(HttpServletRequest req) {
        admin.require(req);
        service.failStaleGenerations();
        Map<String, List<PrintTemplate>> byKind = new TreeMap<>();
        for (PrintTemplate t : templates.findAll()) {
            if (t.isDigitalOnly() || t.getAssetKind() == null || t.getAssetKind().isBlank()) continue;
            byKind.computeIfAbsent(t.getAssetKind(), k -> new ArrayList<>()).add(t);
        }
        List<KindSummary> out = new ArrayList<>();
        for (var e : byKind.entrySet()) {
            List<ProductPhoto> all = photos.findByAssetKindOrderBySortOrderAscCreatedAtAsc(e.getKey());
            List<ProductPhoto> shared = all.stream().filter(p -> p.getTemplateId() == null).toList();
            List<Map<String, Object>> ts = e.getValue().stream()
                .sorted(Comparator.comparing(PrintTemplate::getName, String.CASE_INSENSITIVE_ORDER))
                .map(t -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", t.getId());
                    m.put("name", t.getName());
                    m.put("active", t.isActive());
                    Decoration deco = Decoration.of(t.getPrintSpecJson());
                    m.put("embroidered", deco.embroidery());
                    m.put("decoration", deco.method());
                    m.put("ownPhotos", all.stream().filter(p -> t.getId().equals(p.getTemplateId())).count());
                    return m;
                }).toList();
            String label = e.getValue().stream().filter(PrintTemplate::isActive).map(PrintTemplate::getName)
                .findFirst().orElse(e.getValue().get(0).getName());
            out.add(new KindSummary(e.getKey(), humanKind(e.getKey(), label), shared.size(),
                (int) shared.stream().filter(ProductPhotoService::usable).count(),
                (int) all.stream().filter(p -> ProductPhoto.GENERATING.equals(p.getStatus())).count(),
                ts, PhotoPrompts.known(e.getKey())));
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("kinds", out);
        res.put("canGenerate", service.canGenerate());
        res.put("scenes", PhotoPrompts.SCENES);
        res.put("minLongSide", MIN_LONG_SIDE);
        return res;
    }

    static String humanKind(String kind, String fallback) {
        String s = kind.toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return s.isEmpty() ? fallback : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @GetMapping
    public List<PhotoBody> list(@RequestParam String kind, HttpServletRequest req) {
        admin.require(req);
        return photos.findByAssetKindOrderBySortOrderAscCreatedAtAsc(kind).stream().map(this::toBody).toList();
    }

    @GetMapping("/prompt")
    public Map<String, String> prompt(@RequestParam String kind, @RequestParam(defaultValue = "studio") String scene,
                                      HttpServletRequest req) {
        admin.require(req);
        String label = PhotoPrompts.SCENES.stream().filter(s -> s.key().equals(scene)).map(PhotoPrompts.Scene::label)
            .findFirst().orElse(scene);
        return Map.of("prompt", PhotoPrompts.prompt(kind, scene, null), "label", label);
    }

    @PostMapping("/upload")
    public PhotoBody upload(@RequestParam String kind, @RequestParam MultipartFile file,
                            @RequestParam(required = false) String label,
                            @RequestParam(required = false) String templateId,
                            HttpServletRequest req) throws IOException {
        admin.require(req);
        requireKind(kind, templateId);
        if (file.isEmpty()) throw bad("Choose a photo to upload.");
        if (file.getSize() > MAX_BYTES) throw bad("That photo is over 15 MB. Export it smaller and try again.");
        String type = file.getContentType() == null ? "" : file.getContentType();
        String ext = switch (type) {
            case "image/png" -> "png";
            case "image/jpeg", "image/jpg" -> "jpg";
            default -> throw bad("Upload a PNG or JPEG photo.");
        };
        byte[] bytes = file.getBytes();
        BufferedImage img;
        try {
            img = MockupCompositor.read(bytes);
        } catch (IllegalArgumentException e) {
            throw bad("That file is not a readable PNG or JPEG.");
        }
        if (Math.max(img.getWidth(), img.getHeight()) < MIN_LONG_SIDE) {
            throw bad("That photo is " + img.getWidth() + "×" + img.getHeight() + "px. Use one at least "
                + MIN_LONG_SIDE + "px on its long side so mockups stay sharp.");
        }
        ProductPhoto p = new ProductPhoto();
        p.setAssetKind(kind);
        p.setTemplateId(blankToNull(templateId));
        p.setLabel(blankToNull(label) == null ? stripExt(file.getOriginalFilename()) : label.trim());
        p.setSource("UPLOAD");
        p.setStatus(ProductPhoto.READY);
        p.setWidth(img.getWidth());
        p.setHeight(img.getHeight());
        p.setSortOrder(nextOrder(kind));
        p.setActive(false);
        p.setPrintAreaJson(json.writeValueAsString(PhotoPrompts.guessArea(kind, img.getWidth(), img.getHeight())));
        p = photos.save(p);
        String key = ProductPhotoService.storageKey(kind, p.getId(), ext);
        blobs.upload(key, bytes);
        p.setImageKey(key);
        return toBody(photos.save(p));
    }

    @PostMapping("/generate")
    public ResponseEntity<PhotoBody> generate(@RequestBody GenerateBody body, HttpServletRequest req) {
        admin.require(req);
        if (body == null || body.kind() == null || body.kind().isBlank()) throw bad("Choose a product type.");
        requireKind(body.kind(), body.templateId());
        if (!service.canGenerate()) throw bad("No image model is configured on this server.");
        String scene = body.scene() == null ? "studio" : body.scene();
        String prompt = blankToNull(body.prompt()) == null ? PhotoPrompts.prompt(body.kind(), scene, null) : body.prompt().trim();
        if (prompt.length() > 4000) throw bad("Keep the prompt under 4,000 characters.");
        String label = blankToNull(body.label()) != null ? body.label().trim()
            : PhotoPrompts.SCENES.stream().filter(s -> s.key().equals(scene)).map(PhotoPrompts.Scene::label)
                .findFirst().orElse("Generated");
        ProductPhoto p = service.generate(body.kind(), blankToNull(body.templateId()), label, prompt, nextOrder(body.kind()));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(toBody(p));
    }

    /**
     * A book scene rendered in 3D: three plates of the same size (the scene with a white cover, with
     * a black cover, and the cover's uv) and the cover file sizes it was modelled with. Saved as an
     * inactive photo of {@code kind}; a book's cover file is laid on it with the scene's own light.
     */
    @PostMapping("/scene")
    public PhotoBody scene(@RequestParam String kind, @RequestParam MultipartFile white,
                           @RequestParam MultipartFile dark, @RequestParam MultipartFile uv,
                           @RequestParam double widthMm, @RequestParam double heightMm, @RequestParam double spineMm,
                           @RequestParam double wrapMm, @RequestParam double hingeMm, @RequestParam double faceInsetMm,
                           @RequestParam(defaultValue = "1") double gain,
                           @RequestParam(required = false) String label,
                           @RequestParam(required = false) String templateId,
                           HttpServletRequest req) throws IOException {
        admin.require(req);
        requireKind(kind, templateId);
        for (MultipartFile f : List.of(white, dark, uv)) {
            if (f.isEmpty()) throw bad("Upload all three plates: white, dark and uv.");
            if (f.getSize() > 3 * MAX_BYTES) throw bad("A plate is over 45 MB. Render it smaller and try again.");
            if (!"image/png".equals(f.getContentType())) throw bad("Plates must be PNG files.");
        }
        if (!(widthMm > 0 && heightMm > 0 && spineMm >= 0 && wrapMm >= 0 && hingeMm >= 0 && faceInsetMm >= 0)
            || spineMm >= widthMm || gain <= 0 || gain > 8) {
            throw bad("Give the cover sizes the scene was modelled with, in millimetres, and a gain between 0 and 8.");
        }
        CoverDimensions dims = new CoverDimensions(widthMm, heightMm, spineMm, wrapMm, hingeMm, faceInsetMm);
        try {
            ProductPhoto p = service.saveScene(kind, blankToNull(templateId),
                blankToNull(label) == null ? "3D scene" : label.trim(), white.getBytes(), dark.getBytes(), uv.getBytes(),
                dims, gain, nextOrder(kind));
            if (Math.max(p.getWidth(), p.getHeight()) < MIN_LONG_SIDE) {
                service.deleteScenePlates(p);
                blobs.delete(p.getImageKey());
                photos.delete(p);
                throw bad("Render the plates at least " + MIN_LONG_SIDE + "px on the long side so photos stay sharp.");
            }
            return toBody(p);
        } catch (IllegalArgumentException e) {
            throw bad(e.getMessage());
        }
    }

    @PutMapping("/{id}")
    public PhotoBody update(@PathVariable String id, @RequestBody UpdateBody body, HttpServletRequest req) throws IOException {
        admin.require(req);
        ProductPhoto p = photos.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (body.label() != null) p.setLabel(blankToNull(body.label()));
        if (body.templateId() != null) {
            String t = blankToNull(body.templateId());
            requireKind(p.getAssetKind(), t);
            p.setTemplateId(t);
        }
        if (body.printArea() != null && !body.printArea().isNull()) {
            List<String> errors = validateArea(body.printArea(), p);
            if (!errors.isEmpty()) throw bad(String.join(" ", errors));
            p.setPrintAreaJson(json.writeValueAsString(body.printArea()));
        }
        if (body.transform() != null && !body.transform().isNull()) {
            Map<String, Object> m = json.convertValue(body.transform(), new TypeReference<>() {});
            MockupCompositor.Transform tr = MockupCompositor.transform(m);
            Map<String, Object> clean = new LinkedHashMap<>();
            String fit = tr.fit() == null ? "" : tr.fit().toLowerCase(java.util.Locale.ROOT);
            clean.put("fit", fit.equals("cover") || fit.equals(MockupCompositor.FILL) ? fit : "contain");
            clean.put("rotate", tr.rotate());
            clean.put("opacity", Math.max(0, Math.min(1, tr.opacity())));
            clean.put("blend", "multiply".equalsIgnoreCase(tr.blend()) ? "multiply" : "normal");
            clean.put("mode", tr.mode());
            p.setTransformJson(json.writeValueAsString(clean));
        }
        if (body.sortOrder() != null) p.setSortOrder(body.sortOrder());
        if (body.sectorTags() != null) {
            List<String> tags = cleanTags(body.sectorTags());
            p.setSectorTagsJson(tags.isEmpty() ? null : json.writeValueAsString(tags));
        }
        if (body.showsOn() != null) {
            String on = blankToNull(body.showsOn().strip().replaceAll("\\s+", " "));
            if (on != null && on.length() > 60) throw bad("\"Shows on\" can be up to 60 characters.");
            p.setShowsOn(on);
        }
        if (body.active() != null) {
            if (body.active()) {
                if (!ProductPhoto.READY.equals(p.getStatus()) || p.getImageKey() == null) throw bad("This photo is not ready yet.");
                if (p.getPrintAreaJson() == null) throw bad("Mark where the design goes before turning the photo on.");
            }
            p.setActive(body.active());
        }
        return toBody(photos.save(p));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        photos.findById(id).ifPresent(p -> {
            service.deleteScenePlates(p);
            if (p.getImageKey() != null) blobs.delete(p.getImageKey());
            if (p.getMaskKey() != null) blobs.delete(p.getMaskKey());
            photos.delete(p);
        });
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/image")
    public ResponseEntity<byte[]> image(@PathVariable String id, HttpServletRequest req) throws IOException {
        admin.require(req);
        ProductPhoto p = photos.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (p.getImageKey() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(ProductPhotoService.mime(p.getImageKey())))
            .cacheControl(CacheControl.noCache()).body(service.image(p));
    }

    /** The sample design on the photo; {@code colour} (hex) recolours the product when it has a mask. */
    @GetMapping("/{id}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable String id, @RequestParam(required = false) String colour,
                                          @RequestParam(required = false) String finish,
                                          @RequestParam(required = false) Integer turn, HttpServletRequest req) throws IOException {
        admin.require(req);
        ProductPhoto p = photos.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (p.getImageKey() == null || p.getPrintAreaJson() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (ProductPhotoService.isScene(p)) {
            CoverDimensions dims = service.sceneMeta(p).map(ProductPhotoService.SceneMeta::cover)
                .orElseThrow(() -> bad("This scene's settings cannot be read. Upload it again."));
            return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noCache())
                .body(service.compositeScene(p, sampleSheet(dims)));
        }
        MockupCompositor.Area a = service.area(p);
        Cylinder cyl = cylinder(p);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noCache())
            .body(withSampleSpine(service.composite(p, sampleDesign(sampleRatio(a, cyl, p)), colour, a, service.transform(p),
                decoration(p, finish), cyl, Cylinder.view(turn)), service.spineArea(p), service.transform(p)));
    }

    public record PreviewBody(JsonNode printArea, JsonNode transform) {}

    /** The preview with the print area and settings on screen, before they are saved. */
    @PostMapping("/{id}/preview")
    public ResponseEntity<byte[]> previewUnsaved(@PathVariable String id, @RequestParam(required = false) String colour,
                                                 @RequestParam(required = false) String finish,
                                                 @RequestParam(required = false) Integer turn,
                                                 @RequestBody PreviewBody body, HttpServletRequest req) throws IOException {
        admin.require(req);
        ProductPhoto p = photos.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (p.getImageKey() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        MockupCompositor.Area a;
        MockupCompositor.Area spine;
        if (body.printArea() != null && !body.printArea().isNull()) {
            List<String> errors = validateArea(body.printArea(), p);
            if (!errors.isEmpty()) throw bad(String.join(" ", errors));
            Map<String, Object> m = json.convertValue(body.printArea(), new TypeReference<Map<String, Object>>() {});
            a = MockupCompositor.Area.from(m);
            spine = ProductPhotoService.spineArea(m);
        } else if (p.getPrintAreaJson() != null) {
            a = service.area(p);
            spine = service.spineArea(p);
        } else {
            throw bad("Mark where the design goes first.");
        }
        MockupCompositor.Transform tr = body.transform() != null && body.transform().isObject()
            ? MockupCompositor.transform(json.convertValue(body.transform(), new TypeReference<Map<String, Object>>() {}))
            : service.transform(p);
        Cylinder cyl = cylinder(p);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG).cacheControl(CacheControl.noStore())
            .body(withSampleSpine(service.composite(p, sampleDesign(sampleRatio(a, cyl, p)), colour, a, tr, decoration(p, finish),
                cyl, Cylinder.view(turn)), spine, tr));
    }

    /** The wrap the photo's own template prints round its product, or null. */
    private Cylinder cylinder(ProductPhoto p) {
        if (p.getTemplateId() == null) return null;
        return templates.findById(p.getTemplateId())
            .map(t -> t.getPrintSpecJson() == null ? null : Cylinder.of(PrintSpec.parse(t.getPrintSpecJson(), json)))
            .orElse(null);
    }

    /** The sample is shaped like the real artwork: the whole wrap for a wrapped product, else the area. */
    private double sampleRatio(MockupCompositor.Area a, Cylinder cyl, ProductPhoto p) {
        if (cyl != null) {
            PrintSpec spec = PrintSpec.parse(templates.findById(p.getTemplateId()).orElseThrow().getPrintSpecJson(), json);
            PrintSpec.PrintArea wrap = spec.printAreas().stream().filter(x -> x.circumference() > 0).findFirst().orElseThrow();
            if (wrap.h() > 0) return wrap.w() / wrap.h();
        }
        return a.w() > 0 && a.h() > 0 ? a.w() / a.h() : 1;
    }

    /**
     * {@code finish} {@code embroidery}, {@code engraving} or {@code print} as asked; otherwise how the photo's own
     * template is decorated (a kind's shared photo shows print).
     */
    private Decoration decoration(ProductPhoto p, String finish) {
        Decoration own = p.getTemplateId() == null ? Decoration.PRINT
            : templates.findById(p.getTemplateId()).map(t -> Decoration.of(t.getPrintSpecJson())).orElse(Decoration.PRINT);
        if ("embroidery".equalsIgnoreCase(finish)) return own.embroidery() ? own : Decoration.embroidery(0);
        if ("engraving".equalsIgnoreCase(finish)) return own.engraving() ? own : Decoration.engraving(null);
        if ("print".equalsIgnoreCase(finish)) return Decoration.PRINT;
        return own;
    }

    // ── Product mask: where the product is, so it can be shown in every colour it is sold in ──

    @GetMapping("/{id}/mask")
    public ResponseEntity<byte[]> mask(@PathVariable String id, HttpServletRequest req) throws IOException {
        admin.require(req);
        ProductPhoto p = ready(id);
        if (!ProductPhotoService.recolourable(p)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noCache())
            .body(MockupCompositor.encode(service.mask(p), "png"));
    }

    /** The image model finds the product (one image edit, in the background): 202. */
    @PostMapping("/{id}/mask/find")
    public ResponseEntity<PhotoBody> findProduct(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        ProductPhoto p = ready(id);
        if (!service.canGenerate()) throw bad("No image model is configured on this server.");
        if (ProductPhoto.GENERATING.equals(p.getMaskStatus())) throw bad("The product is already being found in this photo.");
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(toBody(service.maskWithModel(p)));
    }

    /** The vision model finds where the design goes (one vision call, in the background): 202. */
    @PostMapping("/{id}/area/find")
    public ResponseEntity<PhotoBody> findArea(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        ProductPhoto p = ready(id);
        if (!service.canGenerate()) throw bad("No vision model is configured on this server.");
        if (ProductPhoto.GENERATING.equals(p.getPlaceStatus())) throw bad("The print area is already being placed.");
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(toBody(service.placeWithModel(p)));
    }

    /** Selects the product from a clicked point (free); {@code add} extends the current selection. */
    @PostMapping("/{id}/mask/point")
    public PhotoBody maskPoint(@PathVariable String id, @RequestBody PointBody body, HttpServletRequest req) throws IOException {
        admin.require(req);
        ProductPhoto p = ready(id);
        if (body == null || body.x() == null || body.y() == null) throw bad("Click on the product in the photo.");
        if (p.getWidth() != null && p.getHeight() != null
            && (body.x() < 0 || body.y() < 0 || body.x() >= p.getWidth() || body.y() >= p.getHeight())) {
            throw bad("That point is outside the photo.");
        }
        double tol = body.tolerance() == null ? 12 : body.tolerance();
        try {
            return toBody(service.maskFromPoint(p, body.x(), body.y(), tol, Boolean.TRUE.equals(body.add())));
        } catch (IllegalArgumentException e) {
            throw bad(e.getMessage());
        }
    }

    /** A mask made elsewhere: white (or opaque) on the product, black (or clear) elsewhere. */
    @PostMapping("/{id}/mask/upload")
    public PhotoBody maskUpload(@PathVariable String id, @RequestParam MultipartFile file, HttpServletRequest req) throws IOException {
        admin.require(req);
        ProductPhoto p = ready(id);
        if (file.isEmpty() || file.getSize() > MAX_BYTES) throw bad("Upload a PNG mask under 15 MB.");
        BufferedImage img;
        try {
            img = MockupCompositor.read(file.getBytes());
        } catch (IllegalArgumentException e) {
            throw bad("That file is not a readable PNG or JPEG.");
        }
        int w = p.getWidth() == null ? img.getWidth() : p.getWidth();
        int h = p.getHeight() == null ? img.getHeight() : p.getHeight();
        if (Math.abs((double) img.getWidth() / img.getHeight() - (double) w / h) > 0.02) {
            throw bad("The mask must have the photo's proportions (" + w + "×" + h + ").");
        }
        try {
            return toBody(service.saveMask(p, ai.genesisbrands.fulfilment.render.ProductMask.normalise(img, w, h)));
        } catch (IllegalArgumentException e) {
            throw bad(e.getMessage());
        }
    }

    @DeleteMapping("/{id}/mask")
    public PhotoBody clearMask(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        return toBody(service.clearMask(ready(id)));
    }

    private ProductPhoto ready(String id) {
        ProductPhoto p = photos.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!ProductPhoto.READY.equals(p.getStatus()) || p.getImageKey() == null) throw bad("This photo is not ready yet.");
        return p;
    }

    /**
     * A sample cover file for a scene preview at 3 px per mm: the sample design on the front, a
     * plain back, and a dark spine with a light title block, so each part shows where it lands.
     */
    static CoverSheet sampleSheet(CoverDimensions d) {
        double k = 3;
        int w = (int) Math.round(d.widthMm() * k), h = (int) Math.round(d.heightMm() * k);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(0x1f4e79));
        g.fillRect(0, 0, w, h);
        int sx = (int) Math.round(d.spineXMm() * k), sw = (int) Math.round(d.spineMm() * k);
        g.setColor(new Color(0x2b3a55));
        g.fillRect(sx, 0, sw, h);
        g.setColor(new Color(0xf4f1ea));
        g.fillRect(sx + sw / 3, h / 6, Math.max(1, sw / 3), h / 3);
        // the sample sits on the front face only, so its frame never lands on the hinge or the wrap
        int fx = (int) Math.round((d.spineXMm() + d.spineMm() + d.hingeMm()) * k);
        int fy = (int) Math.round(d.wrapMm() * k);
        int fw = (int) Math.round((d.widthMm() - d.wrapMm()) * k) - fx, fh = h - 2 * fy;
        if (fw > 0 && fh > 0) {
            BufferedImage front = MockupCompositor.read(sampleDesign((double) fw / fh));
            g.drawImage(front, fx, fy, fw, fh, null);
        }
        g.dispose();
        return new CoverSheet(img, k, d, true);
    }

    /** A recognisable sample design at the area's aspect ratio: a coloured panel, a mark and a word. */
    static byte[] sampleDesign(double ratio) {
        int w = ratio >= 1 ? 1200 : (int) Math.max(200, Math.round(1200 * ratio));
        int h = ratio >= 1 ? (int) Math.max(200, Math.round(1200 / ratio)) : 1200;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x1f4e79));
        g.fillRect(0, 0, w, h);
        int s = Math.min(w, h);
        g.setColor(new Color(0xf2b134));
        g.fillOval(w / 2 - s / 5, h / 2 - s / 3, s * 2 / 5, s * 2 / 5);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(Math.max(4, s / 60f)));
        g.drawRect(s / 20, s / 20, w - s / 10, h - s / 10);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(24, s / 8)));
        String word = "SAMPLE";
        int tw = g.getFontMetrics().stringWidth(word);
        g.drawString(word, (w - tw) / 2, h / 2 + s / 5 + g.getFontMetrics().getAscent() / 2);
        g.dispose();
        return MockupCompositor.encode(img, "png");
    }

    /** Problems with a print area: inside the photo, positive size, and four corners when it has them. */
    List<String> validateArea(JsonNode n, ProductPhoto p) {
        List<String> errors = new ArrayList<>();
        if (!n.isObject()) return List.of("The print area must be an object.");
        Map<String, Object> m = json.convertValue(n, new TypeReference<>() {});
        if (n.has("corners") && !(n.get("corners").isArray() && n.get("corners").size() == 4)) {
            errors.add("A perspective area needs exactly four corners.");
            return errors;
        }
        if (n.has("bends") && !n.has("corners")) {
            errors.add("A curved area needs its four corners as well as its bends.");
            return errors;
        }
        MockupCompositor.Area a;
        try {
            a = MockupCompositor.Area.from(m);
        } catch (IllegalArgumentException e) {
            return List.of("The print area's corners do not form a surface.");
        }
        if (n.has("corners") && !a.quad()) errors.add("Each corner must be a pair of numbers.");
        if (n.has("bends") && !a.curved()) errors.add("A curved area needs four bend points, each a pair of numbers.");
        if (a.w() < 4 || a.h() < 4) errors.add("The print area is too small.");
        int pw = p.getWidth() == null ? Integer.MAX_VALUE : p.getWidth();
        int ph = p.getHeight() == null ? Integer.MAX_VALUE : p.getHeight();
        double slack = 2;
        if (a.x() < -slack || a.y() < -slack || a.x() + a.w() > pw + slack || a.y() + a.h() > ph + slack) {
            errors.add("The print area must stay inside the photo.");
        }
        // A book photo may mark its spine strip too: four corners, top-left first, inside the photo.
        if (n.has("spine") && !n.get("spine").isNull()) {
            JsonNode sp = n.get("spine");
            MockupCompositor.Area s = sp.isObject() && sp.has("corners") ? ProductPhotoService.spineArea(m) : null;
            if (s == null) {
                errors.add("The spine strip needs exactly four corners, each a pair of numbers.");
            } else if (s.x() < -slack || s.y() < -slack || s.x() + s.w() > pw + slack || s.y() + s.h() > ph + slack) {
                errors.add("The spine strip must stay inside the photo.");
            }
        }
        return errors;
    }

    /** A sample spine for the admin preview: a dark spine with a light hinge on its right, as on a front photo. */
    private static java.awt.image.BufferedImage sampleSpine() {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(56, 400, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = img.createGraphics();
        g.setColor(new java.awt.Color(0x2b3a55));
        g.fillRect(0, 0, 24, 400);
        g.setColor(new java.awt.Color(0xe07a3f));
        g.fillRect(24, 0, 32, 400);
        g.setColor(new java.awt.Color(0xf4f1ea));
        g.fillRect(8, 40, 8, 120);
        g.dispose();
        return img;
    }

    /** The preview with the sample spine on the spine strip, when the print area marks one. */
    private byte[] withSampleSpine(byte[] jpg, MockupCompositor.Area spine, MockupCompositor.Transform tr) throws IOException {
        if (spine == null) return jpg;
        return MockupCompositor.encode(ProductPhotoService.withSpine(MockupCompositor.read(jpg), spine, sampleSpine(), tr), "jpg");
    }

    private void requireKind(String kind, String templateId) {
        String t = blankToNull(templateId);
        if (t == null) return;
        PrintTemplate tpl = templates.findById(t).orElseThrow(() -> bad("That template does not exist."));
        if (!kind.equals(tpl.getAssetKind())) throw bad("That template is a different product type.");
    }

    private int nextOrder(String kind) {
        return photos.findByAssetKindOrderBySortOrderAscCreatedAtAsc(kind).stream()
            .mapToInt(ProductPhoto::getSortOrder).max().orElse(-1) + 1;
    }

    PhotoBody toBody(ProductPhoto p) {
        return new PhotoBody(p.getId(), p.getAssetKind(), p.getTemplateId(), p.getLabel(), p.getWidth(), p.getHeight(),
            parse(p.getPrintAreaJson()), parse(p.getTransformJson()), p.getSortOrder(), p.isActive(), p.getSource(),
            p.getPrompt(), p.getStatus(), p.getError(),
            p.getImageKey() == null ? null : "/api/admin/fulfilment/product-photos/" + p.getId() + "/image?v=" + p.version(),
            p.version(),
            ProductPhotoService.recolourable(p) ? "/api/admin/fulfilment/product-photos/" + p.getId() + "/mask?v=" + p.version() : null,
            p.getMaskStatus(), p.getPlaceStatus(),
            ProductPhotoService.tags(p, json), p.getShowsOn());
    }

    /** Sector keys: lower case letters, digits and hyphens, at most 12 of 40 characters each. */
    static List<String> cleanTags(List<String> raw) {
        List<String> out = new java.util.ArrayList<>();
        for (String t : raw) {
            if (t == null) continue;
            String k = t.strip().toLowerCase(java.util.Locale.ROOT).replaceAll("[\\s_]+", "-");
            if (k.isEmpty()) continue;
            if (!k.matches("[a-z0-9][a-z0-9-]{0,39}")) throw bad("A sector is a short key such as coffee or pet-care: \"" + t + "\" is not.");
            if (!out.contains(k)) out.add(k);
        }
        if (out.size() > 12) throw bad("A photo can be for up to 12 sectors.");
        return out;
    }

    private JsonNode parse(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return json.readTree(s);
        } catch (IOException e) {
            return null;
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String stripExt(String name) {
        if (name == null || name.isBlank()) return "Uploaded photo";
        int dot = name.lastIndexOf('.');
        String s = dot > 0 ? name.substring(0, dot) : name;
        return s.length() > 120 ? s.substring(0, 120) : s;
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> onStatus(ResponseStatusException e) {
        String msg = e.getReason() == null ? e.getStatusCode().toString() : e.getReason();
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", msg, "errors", List.of(msg)));
    }
}
