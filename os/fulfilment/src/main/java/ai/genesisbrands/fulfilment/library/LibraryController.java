package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.ProductPhoto;
import ai.genesisbrands.fulfilment.photos.MockupColours;
import ai.genesisbrands.fulfilment.photos.ProductPhotoService;
import ai.genesisbrands.fulfilment.resources.ResourceService;
import ai.genesisbrands.fulfilment.render.Cylinder;
import ai.genesisbrands.fulfilment.render.Decoration;
import ai.genesisbrands.fulfilment.render.MockupCompositor;
import ai.genesisbrands.fulfilment.render.TwoUpScene;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.fulfilment.render.ProductSketch;
import ai.genesisbrands.fulfilment.templates.AcceptedKinds;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The signed-in client's brand kit and the template gallery. The client is always the
 * session's, never a request parameter. Template data is client-safe: no partner SKUs, costs or
 * routing ever leave this class.
 */
@RestController
@RequestMapping("/api/client")
@RequiredArgsConstructor
public class LibraryController {

    /**
     * A template as the gallery shows it. {@code accepts} lists the asset kinds it prints from their
     * own finished file ({@code printSpec.accepts}); empty for a template designed from the brand.
     */
    public record TemplateCard(String id, String name, String category, String assetKind, List<String> sectorTags,
                               boolean digitalOnly, String size, String previewUrl, LibraryEntry.Price fromPrice,
                               List<String> photos, List<String> accepts) {}

    private static final java.util.regex.Pattern ASSET_PREVIEW =
        java.util.regex.Pattern.compile("^/api/client/library/assets/([^/?]+)/preview$");

    private final LibraryService library;
    private final ClientAssetStore store;
    private final PrintTemplateRepository templates;
    private final BlobStorageService blobs;
    private final ClientAuthHelper clientAuth;
    private final ObjectMapper json;
    private final ProductPhotoService photos;
    private final ResourceService resources;

    @GetMapping("/library")
    public LibraryService.Library mine(@RequestParam(defaultValue = "false") boolean showAll, HttpServletRequest req) {
        LibraryService.Library lib = library.library(clientId(req), showAll);
        Map<String, List<ProductPhoto>> byTemplate = new HashMap<>();
        List<LibraryEntry> entries = lib.entries().stream().map(e -> withMockups(e, byTemplate)).toList();
        return new LibraryService.Library(entries, lib.hiddenCount(), lib.showAll(), lib.inProgress(),
            lib.statusNote(), lib.pending(), lib.alternates(), lib.identity());
    }

    /**
     * A design for a printable product shows on that product's photos; when a photo has a product
     * mask, the entry also lists the colours the product is sold in, to show it in each.
     */
    private LibraryEntry withMockups(LibraryEntry e, Map<String, List<ProductPhoto>> byTemplate) {
        if (e.templateId() == null || e.previewUrl() == null) return e;
        var m = ASSET_PREVIEW.matcher(e.previewUrl());
        if (!m.matches()) return e;
        List<ProductPhoto> ps = byTemplate.computeIfAbsent(e.templateId(),
            id -> templates.findById(id).map(photos::forTemplate).orElse(List.of()));
        if (ps.isEmpty()) return e;
        String assetId = m.group(1);
        List<LibraryEntry.Colour> colours = List.of();
        if (ps.stream().anyMatch(ProductPhotoService::recolourable)) {
            colours = swatches(e.templateId()).stream()
                .map(s -> new LibraryEntry.Colour(s.key(), s.label(), s.hex())).toList();
        }
        List<Integer> turns = cylinder(e.templateId()) == null ? List.of()
            : java.util.Arrays.stream(Cylinder.TURNS).boxed().toList();
        return e.withMockups(ps.stream().map(p -> "/api/client/library/assets/" + assetId + "/mockups/"
            + e.templateId() + "/" + p.getId() + "?v=" + p.version()).toList(), colours.size() > 1 ? colours : List.of(),
            turns);
    }

    /** The wrap a template prints round its product (a mug), or null. */
    private Cylinder cylinder(String templateId) {
        return templates.findById(templateId).map(t -> t.getPrintSpecJson() == null ? null
            : Cylinder.of(PrintSpec.parse(t.getPrintSpecJson(), json))).orElse(null);
    }

    private List<MockupColours.Swatch> swatches(String templateId) {
        return templates.findById(templateId)
            .map(t -> MockupColours.of(t.getOptionsSchemaJson(), resources.offeredColours(t)))
            .orElse(List.of());
    }

    /** The client's design composited onto one of its product's photos; cached per photo version. */
    @GetMapping("/library/assets/{assetId}/mockups/{templateId}/{photoId}")
    public ResponseEntity<byte[]> designMockup(@PathVariable String assetId, @PathVariable String templateId,
                                               @PathVariable String photoId,
                                               @RequestParam(required = false) String colour,
                                               @RequestParam(required = false) Integer turn,
                                               HttpServletRequest req) throws IOException {
        String clientRef = clientId(req);
        ClientAsset a = owned(clientRef, assetId);
        if (a.getPreviewKey() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No preview");
        PrintTemplate t = templates.findById(templateId).filter(x -> !x.isDigitalOnly())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such product"));
        ProductPhoto p = photos.find(photoId).filter(x -> photos.belongsTo(x, t))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such photo"));
        long designVersion = a.getUpdatedAt() == null ? 0 : a.getUpdatedAt().toEpochMilli();
        // Only a colour the product is sold in, and only on a photo that can be recoloured.
        String hex = ProductPhotoService.recolourable(p) && colour != null
            ? MockupColours.find(swatches(t.getId()), colour).map(MockupColours.Swatch::hex).orElse(null) : null;
        Decoration decoration = Decoration.of(t.getPrintSpecJson());
        Cylinder cyl = t.getPrintSpecJson() == null ? null : Cylinder.of(PrintSpec.parse(t.getPrintSpecJson(), json));
        int view = cyl == null ? 0 : Cylinder.view(turn);
        String formatKey = "mockup-" + p.getId() + "-" + p.version() + "-" + designVersion
            + (hex == null ? "" : "-" + hex.substring(1)) + decoration.cacheTag()
            + (cyl == null ? "" : "-w" + view) + (photos.round(p) ? "-round" : "")
            + (photos.transform(p).wrap() ? "-aop" : "");
        String key = ClientAssetStore.keyFor(clientRef, a.getId(), formatKey);
        byte[] jpg;
        try {
            jpg = store.get(clientRef, key);
        } catch (IOException | RuntimeException miss) {
            jpg = photos.composite(p, store.get(clientRef, a.getPreviewKey()), hex, decoration, cyl, view);
            try {
                store.put(clientRef, a.getId(), formatKey, jpg);
            } catch (IOException ignored) {
                // serve it anyway; the next view composites again
            }
        }
        return file(jpg, "image/jpeg", null);
    }

    /**
     * Both sides of a flat two-sided design (a business card) on a desk, front over back;
     * cached per design version. 404 when the design does not have two flat sides.
     */
    @GetMapping("/library/assets/{assetId}/two-up")
    public ResponseEntity<byte[]> twoUp(@PathVariable String assetId, HttpServletRequest req) throws IOException {
        String clientRef = clientId(req);
        ClientAsset a = owned(clientRef, assetId);
        List<ClientAssetStore.StoredFormat> formats = storedFormats(a);
        PrintSpec spec = a.getTemplateId() == null ? null : templates.findById(a.getTemplateId())
            .filter(t -> t.getPrintSpecJson() != null)
            .map(t -> PrintSpec.parse(t.getPrintSpecJson(), json)).orElse(null);
        if (!TwoUpScene.fits(spec, formats)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No two sides");
        long designVersion = a.getUpdatedAt() == null ? 0 : a.getUpdatedAt().toEpochMilli();
        String formatKey = "two-up-" + designVersion;
        String key = ClientAssetStore.keyFor(clientRef, a.getId(), formatKey);
        byte[] jpg;
        try {
            jpg = store.get(clientRef, key);
        } catch (IOException | RuntimeException miss) {
            List<String> sides = TwoUpScene.sideKeys(formats);
            jpg = TwoUpScene.jpg(MockupCompositor.read(store.get(clientRef, sides.get(0))),
                MockupCompositor.read(store.get(clientRef, sides.get(1))));
            try {
                store.put(clientRef, a.getId(), formatKey, jpg);
            } catch (IOException ignored) {
                // serve it anyway; the next view draws it again
            }
        }
        return file(jpg, "image/jpeg", null);
    }

    private List<ClientAssetStore.StoredFormat> storedFormats(ClientAsset a) {
        try {
            return a.getFormatsJson() == null ? List.of()
                : json.readValue(a.getFormatsJson(), new TypeReference<List<ClientAssetStore.StoredFormat>>() {});
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * A blank product photo, for the gallery's product tiles; with {@code colour} (a colour key the
     * product is sold in) a recolourable photo shows the product in that colour.
     */
    @GetMapping("/templates/{templateId}/photos/{photoId}")
    public ResponseEntity<byte[]> productPhoto(@PathVariable String templateId, @PathVariable String photoId,
                                               @RequestParam(required = false) String colour,
                                               HttpServletRequest req) throws IOException {
        clientId(req);
        PrintTemplate t = templates.findById(templateId).filter(PrintTemplate::isActive)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such template"));
        ProductPhoto p = photos.find(photoId).filter(x -> photos.belongsTo(x, t))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such photo"));
        if (colour != null && !colour.isBlank() && ProductPhotoService.recolourable(p)) {
            String hex = MockupColours.find(swatches(t.getId()), colour).map(MockupColours.Swatch::hex).orElse(null);
            byte[] jpg = hex == null ? null : photos.recolouredPhoto(p, hex);
            if (jpg != null) return file(jpg, "image/jpeg", null);
        }
        return file(photos.image(p), ProductPhotoService.mime(p.getImageKey()), null);
    }

    @GetMapping("/library/assets/{assetId}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable String assetId, HttpServletRequest req) throws IOException {
        String clientRef = clientId(req);
        ClientAsset a = owned(clientRef, assetId);
        if (a.getPreviewKey() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No preview");
        return file(store.get(clientRef, a.getPreviewKey()), "image/png", null);
    }

    @GetMapping("/library/assets/{assetId}/files/{formatKey}")
    public ResponseEntity<byte[]> format(@PathVariable String assetId, @PathVariable String formatKey,
                                         @RequestParam(defaultValue = "true") boolean download,
                                         HttpServletRequest req) throws IOException {
        String clientRef = clientId(req);
        ClientAsset a = owned(clientRef, assetId);
        List<ClientAssetStore.StoredFormat> formats;
        try {
            formats = a.getFormatsJson() == null ? List.of()
                : json.readValue(a.getFormatsJson(), new TypeReference<List<ClientAssetStore.StoredFormat>>() {});
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such format");
        }
        ClientAssetStore.StoredFormat f = formats.stream().filter(x -> x.key().equals(formatKey)).findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such format"));
        String name = slug(a.getLabel() == null ? a.getKind() : a.getLabel()) + "." + extension(f);
        return file(store.get(clientRef, f.storageKey()), f.mime(), download ? name : null);
    }

    /**
     * The template gallery. With {@code assetKind} (the kind of the file being used, or a
     * deliverable's print kind), only the templates that file may go on ({@link AcceptedKinds}).
     * Without it, the templates designed from the brand: one printed from a finished file (a book)
     * is reached from that file, never designed from nothing.
     */
    @GetMapping("/templates")
    public List<TemplateCard> gallery(@RequestParam(required = false) String assetKind, HttpServletRequest req) {
        String clientRef = clientId(req);
        Map<String, LibraryEntry.Price> prices = new HashMap<>();
        List<TemplateCard> out = new ArrayList<>();
        List<PrintTemplate> active = templates.findByActiveTrueOrderByCategoryAscNameAsc();
        List<PrintTemplate> shown = assetKind == null || assetKind.isBlank()
            ? active.stream().filter(t -> !AcceptedKinds.printsAsIs(t)).toList()
            : AcceptedKinds.filter(assetKind, active);
        for (PrintTemplate t : shown) {
            out.add(card(t, t.isDigitalOnly() ? null : library.price(t.getId(), prices, clientRef)));
        }
        return out;
    }

    @GetMapping("/templates/{templateId}/mockup")
    public ResponseEntity<byte[]> mockup(@PathVariable String templateId, HttpServletRequest req) throws IOException {
        clientId(req);
        PrintTemplate t = templates.findById(templateId).filter(PrintTemplate::isActive)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such template"));
        String key = mockupKey(t);
        if (key == null) return sketch(t);
        byte[] bytes;
        try {
            bytes = blobs.download(key);
        } catch (IOException | RuntimeException e) {
            return sketch(t);
        }
        String type = key.toLowerCase().endsWith(".jpg") || key.toLowerCase().endsWith(".jpeg") ? "image/jpeg"
            : key.toLowerCase().endsWith(".webp") ? "image/webp" : "image/png";
        return file(bytes, type, null);
    }

    // ── helpers ──

    private TemplateCard card(PrintTemplate t, LibraryEntry.Price price) {
        List<String> shots = photos.forTemplate(t).stream()
            .map(p -> "/api/client/templates/" + t.getId() + "/photos/" + p.getId() + "?v=" + p.version()).toList();
        String fallback = mockupKey(t) == null && t.isDigitalOnly() ? null : "/api/client/templates/" + t.getId() + "/mockup";
        return new TemplateCard(t.getId(), t.getName(), t.getCategory(), t.getAssetKind(), strings(t.getSectorTagsJson()),
            t.isDigitalOnly(), size(t.getPrintSpecJson()), shots.isEmpty() ? fallback : shots.get(0), price, shots,
            AcceptedKinds.of(t));
    }

    /** The brandless drawing of a printable product, for a template without an uploaded photo. */
    private ResponseEntity<byte[]> sketch(PrintTemplate t) {
        if (t.isDigitalOnly()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No mockup");
        String svg = ProductSketch.svg(t.getAssetKind(), t.getPrintSpecJson(), t.getOptionsSchemaJson(), json);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("image/svg+xml"))
            .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
            .body(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private List<String> strings(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        try {
            return json.readValue(raw, new TypeReference<List<String>>() {});
        } catch (IOException e) {
            return List.of();
        }
    }

    /** "85 × 55 mm" from {@code printSpec.trim}, or null. */
    private String size(String printSpec) {
        if (printSpec == null || printSpec.isBlank()) return null;
        try {
            JsonNode trim = json.readTree(printSpec).path("trim");
            if (!trim.hasNonNull("w") || !trim.hasNonNull("h")) return null;
            return trim.get("w").asText() + " × " + trim.get("h").asText() + " " + trim.path("unit").asText("mm");
        } catch (IOException e) {
            return null;
        }
    }

    private String mockupKey(PrintTemplate t) {
        if (t.getMockupsJson() == null || t.getMockupsJson().isBlank()) return null;
        try {
            for (JsonNode m : json.readTree(t.getMockupsJson())) {
                String k = m.path("imageKey").asText("");
                if (!k.isBlank() && !k.contains("..")) return k;
            }
        } catch (IOException e) {
            // unreadable mockups: no preview
        }
        return null;
    }

    private ClientAsset owned(String clientRef, String assetId) {
        return library.ownedAsset(clientRef, assetId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such asset"));
    }

    private static ResponseEntity<byte[]> file(byte[] data, String mime, String downloadName) {
        ResponseEntity.BodyBuilder b = ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(mime == null ? "application/octet-stream" : mime))
            .header(HttpHeaders.CACHE_CONTROL, "private, max-age=300")
            .header("X-Content-Type-Options", "nosniff");
        if (downloadName != null) {
            b.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(downloadName).build().toString());
        }
        return b.body(data);
    }

    static String slug(String label) {
        String s = label.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return s.isEmpty() ? "asset" : s;
    }

    private static String extension(ClientAssetStore.StoredFormat f) {
        String k = f.key().replaceAll("^print-", "");
        return k.matches("[a-z0-9]{2,5}") ? k : "bin";
    }

    private String clientId(HttpServletRequest req) {
        return clientAuth.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }

    /**
     * Makes one of the client's printable deliverables (a brand book) usable on a product that
     * prints it as it is: returns {@code {assetId}} for the brand kit's "Use it on" step.
     */
    @PostMapping("/library/deliverables/{entryId}/print-file")
    public Map<String, String> printFile(@PathVariable String entryId, HttpServletRequest req) {
        String clientRef = clientId(req);
        try {
            return Map.of("assetId", library.printFileFor(clientRef, entryId));
        } catch (LibraryService.PrintFileException e) {
            throw new ResponseStatusException(HttpStatus.valueOf(e.status()), e.getMessage());
        }
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> refused(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode())
            .body(Map.of("message", e.getReason() == null ? "The request was refused." : e.getReason()));
    }
}
