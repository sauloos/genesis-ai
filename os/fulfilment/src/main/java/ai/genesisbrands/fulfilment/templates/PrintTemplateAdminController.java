package ai.genesisbrands.fulfilment.templates;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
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

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Admin CRUD for {@link PrintTemplate}s under {@code /api/admin/fulfilment/templates}.
 * <ul>
 *   <li>{@code GET /} (optional {@code ?category=}, {@code ?includeInactive=true}), {@code GET /{id}}</li>
 *   <li>{@code POST /}, {@code PUT /{id}}, {@code DELETE /{id}}: the body is {@link TemplateBody};
 *       JSON fields are real JSON, not strings. Shapes are checked by {@link TemplateSpecValidator}
 *       and a failure is a 400 with {@code {"message": "...", "errors": [...]}}.</li>
 *   <li>{@code POST /{id}/active} with {@code {"active": true}}: the active toggle.</li>
 *   <li>{@code POST /validate}: dry-run validation of a body, 200 with {@code {"errors": [...]}}.</li>
 *   <li>{@code POST /{id}/mockups} multipart ({@code key}, {@code file}, optional {@code printArea},
 *       {@code transform} JSON): stores the image via BlobStorageService under
 *       {@code fulfilment/templates/<id>/mockups/} and upserts the entry in {@code mockups}.
 *       {@code DELETE /{id}/mockups/{key}}, {@code GET /{id}/mockups/{key}/image} (admin preview).</li>
 * </ul>
 * Partner SKUs and base costs are admin-only; no client-facing endpoint reads this controller.
 */
@RestController
@RequestMapping("/api/admin/fulfilment/templates")
public class PrintTemplateAdminController {

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,60}");
    private static final long MAX_IMAGE_BYTES = 6L * 1024 * 1024;
    private static final Map<String, String> EXT = Map.of("image/png", "png", "image/jpeg", "jpg", "image/webp", "webp");

    /**
     * Request and response body. {@code sectorTags}: list of strings. {@code printSpec},
     * {@code optionsSchema}: see {@link TemplateSpecValidator}. {@code partnerSkus}: object of
     * partner id to SKU string. {@code baseCost}: object of currency to unit cost estimate.
     */
    public record TemplateBody(String id, String name, String category, String assetKind, Boolean active,
                               Boolean digitalOnly, String producedBy, JsonNode sectorTags, JsonNode printSpec,
                               JsonNode optionsSchema, JsonNode mockups, JsonNode partnerSkus, JsonNode baseCost) {}

    private final PrintTemplateRepository templates;
    private final BlobStorageService blobs;
    private final CommerceAdminGuard admin;
    private final ObjectMapper json = new ObjectMapper();

    public PrintTemplateAdminController(PrintTemplateRepository templates, BlobStorageService blobs,
                                        CommerceAdminGuard admin) {
        this.templates = templates;
        this.blobs = blobs;
        this.admin = admin;
    }

    @GetMapping
    public List<TemplateBody> list(@RequestParam(required = false) String category,
                                   @RequestParam(defaultValue = "true") boolean includeInactive,
                                   HttpServletRequest req) {
        admin.require(req);
        return templates.findAll().stream()
            .filter(t -> category == null || category.equals(t.getCategory()))
            .filter(t -> includeInactive || t.isActive())
            .sorted((a, b) -> (a.getCategory() + a.getName()).compareToIgnoreCase(b.getCategory() + b.getName()))
            .map(this::toBody).toList();
    }

    @GetMapping("/{id}")
    public TemplateBody get(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        return toBody(find(id));
    }

    @PostMapping
    public TemplateBody create(@RequestBody TemplateBody body, HttpServletRequest req) {
        admin.require(req);
        PrintTemplate t = new PrintTemplate();
        apply(t, body, true);
        return toBody(templates.save(t));
    }

    @PutMapping("/{id}")
    public TemplateBody update(@PathVariable String id, @RequestBody TemplateBody body, HttpServletRequest req) {
        admin.require(req);
        PrintTemplate t = find(id);
        apply(t, body, false);
        return toBody(templates.save(t));
    }

    @DeleteMapping("/{id}")
    public Map<String, String> delete(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        templates.delete(find(id));
        return Map.of("status", "deleted");
    }

    @PostMapping("/{id}/active")
    public TemplateBody setActive(@PathVariable String id, @RequestBody Map<String, Boolean> body, HttpServletRequest req) {
        admin.require(req);
        PrintTemplate t = find(id);
        t.setActive(Boolean.TRUE.equals(body.get("active")));
        return toBody(templates.save(t));
    }

    @PostMapping("/validate")
    public Map<String, List<String>> validate(@RequestBody TemplateBody body, HttpServletRequest req) {
        admin.require(req);
        return Map.of("errors", errors(body, !Boolean.TRUE.equals(body.digitalOnly())));
    }

    @PostMapping("/{id}/mockups")
    public TemplateBody uploadMockup(@PathVariable String id, @RequestParam String key,
                                     @RequestParam(required = false) String printArea,
                                     @RequestParam(required = false) String transform,
                                     @RequestParam("file") MultipartFile file, HttpServletRequest req) throws IOException {
        admin.require(req);
        PrintTemplate t = find(id);
        if (!KEY.matcher(key).matches()) throw bad("Mockup key must be letters, digits, - or _ (max 60)");
        String ext = EXT.get(file.getContentType());
        if (ext == null) throw bad("Mockup must be a PNG, JPEG or WebP image");
        if (file.isEmpty() || file.getSize() > MAX_IMAGE_BYTES) throw bad("Mockup must be 1 byte to 6 MB");
        JsonNode transformNode = null;
        if (transform != null && !transform.isBlank()) {
            try { transformNode = json.readTree(transform); } catch (Exception e) { throw bad("transform is not valid JSON"); }
        }
        String imageKey = "fulfilment/templates/" + t.getId() + "/mockups/" + key + "." + ext;
        ArrayNode list = array(t.getMockupsJson());
        for (int i = list.size() - 1; i >= 0; i--) {
            if (key.equals(list.get(i).path("key").asText())) {
                String old = list.get(i).path("imageKey").asText("");
                if (!old.isEmpty() && !old.equals(imageKey)) blobs.delete(old);
                list.remove(i);
            }
        }
        blobs.upload(imageKey, file.getBytes());
        ObjectNode entry = json.createObjectNode().put("key", key).put("imageKey", imageKey);
        if (printArea != null && !printArea.isBlank()) entry.put("printArea", printArea);
        if (transformNode != null) entry.set("transform", transformNode);
        list.add(entry);
        t.setMockupsJson(list.toString());
        return toBody(templates.save(t));
    }

    @DeleteMapping("/{id}/mockups/{key}")
    public TemplateBody deleteMockup(@PathVariable String id, @PathVariable String key, HttpServletRequest req) {
        admin.require(req);
        PrintTemplate t = find(id);
        ArrayNode list = array(t.getMockupsJson());
        for (int i = list.size() - 1; i >= 0; i--) {
            if (key.equals(list.get(i).path("key").asText())) {
                String old = list.get(i).path("imageKey").asText("");
                if (!old.isEmpty()) blobs.delete(old);
                list.remove(i);
            }
        }
        t.setMockupsJson(list.toString());
        return toBody(templates.save(t));
    }

    @GetMapping("/{id}/mockups/{key}/image")
    public ResponseEntity<byte[]> mockupImage(@PathVariable String id, @PathVariable String key, HttpServletRequest req)
        throws IOException {
        admin.require(req);
        for (JsonNode m : array(find(id).getMockupsJson())) {
            if (key.equals(m.path("key").asText())) {
                String imageKey = m.path("imageKey").asText();
                String type = imageKey.endsWith(".png") ? "image/png" : imageKey.endsWith(".webp") ? "image/webp" : "image/jpeg";
                return ResponseEntity.ok().header(HttpHeaders.CONTENT_TYPE, type)
                    .header(HttpHeaders.CACHE_CONTROL, "private, max-age=60").body(blobs.download(imageKey));
            }
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such mockup");
    }

    private void apply(PrintTemplate t, TemplateBody b, boolean creating) {
        if (creating || b.name() != null) {
            if (b.name() == null || b.name().isBlank()) throw bad("name is required");
            t.setName(b.name().trim());
        }
        if (creating || b.category() != null) {
            if (b.category() == null || !KEY.matcher(b.category().trim()).matches()) throw bad("category is required (letters, digits, - or _)");
            t.setCategory(b.category().trim());
        }
        if (b.assetKind() != null) t.setAssetKind(blankToNull(b.assetKind()));
        if (b.active() != null) t.setActive(b.active());
        if (b.digitalOnly() != null) t.setDigitalOnly(b.digitalOnly());
        if (b.producedBy() != null) t.setProducedBy(blankToNull(b.producedBy()));
        List<String> errs = errors(b, creating && !t.isDigitalOnly());
        if (!errs.isEmpty()) throw new Invalid(errs);
        if (b.sectorTags() != null) t.setSectorTagsJson(text(b.sectorTags()));
        if (b.printSpec() != null) t.setPrintSpecJson(text(b.printSpec()));
        if (b.optionsSchema() != null) t.setOptionsSchemaJson(text(b.optionsSchema()));
        if (b.partnerSkus() != null) t.setPartnerSkusJson(text(b.partnerSkus()));
        if (b.baseCost() != null) t.setBaseCostJson(text(b.baseCost()));
        // mockups are managed by the upload endpoints, never by the body
    }

    private List<String> errors(TemplateBody b, boolean requireSpec) {
        List<String> errs = new ArrayList<>();
        if (b.printSpec() != null || requireSpec) {
            errs.addAll(TemplateSpecValidator.validatePrintSpec(text(b.printSpec()), requireSpec));
        }
        errs.addAll(TemplateSpecValidator.validateOptionsSchema(text(b.optionsSchema())));
        errs.addAll(TemplateSpecValidator.validateCurrencyMap(text(b.baseCost()), "baseCost"));
        if (b.sectorTags() != null && !b.sectorTags().isNull()
            && !(b.sectorTags().isArray() && allText(b.sectorTags()))) errs.add("sectorTags: must be a list of strings");
        if (b.partnerSkus() != null && !b.partnerSkus().isNull()
            && !(b.partnerSkus().isObject() && allText(b.partnerSkus()))) errs.add("partnerSkus: must be an object of partner id to SKU text");
        return errs;
    }

    private static boolean allText(JsonNode node) {
        for (JsonNode n : node) if (!n.isTextual()) return false;
        return true;
    }

    private String text(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isTextual()) return node.asText().isBlank() ? null : node.asText();
        return node.toString();
    }

    private JsonNode parse(String text) {
        if (text == null || text.isBlank()) return null;
        try { return json.readTree(text); } catch (Exception e) { return null; }
    }

    private ArrayNode array(String text) {
        JsonNode n = parse(text);
        return n != null && n.isArray() ? (ArrayNode) n : json.createArrayNode();
    }

    private TemplateBody toBody(PrintTemplate t) {
        return new TemplateBody(t.getId(), t.getName(), t.getCategory(), t.getAssetKind(), t.isActive(),
            t.isDigitalOnly(), t.getProducedBy(), parse(t.getSectorTagsJson()), parse(t.getPrintSpecJson()),
            parse(t.getOptionsSchemaJson()), parse(t.getMockupsJson()), parse(t.getPartnerSkusJson()),
            parse(t.getBaseCostJson()));
    }

    private PrintTemplate find(String id) {
        return templates.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown template"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** Spec validation failure: carries every error for the editor. */
    static final class Invalid extends RuntimeException {
        final transient List<String> errors;

        Invalid(List<String> errors) {
            super("The template has " + errors.size() + " problem(s)");
            this.errors = errors;
        }
    }

    @ExceptionHandler(Invalid.class)
    public ResponseEntity<Map<String, Object>> invalid(Invalid e) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON)
            .body(Map.of("message", e.getMessage(), "errors", e.errors));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> refused(ResponseStatusException e) {
        return CommerceAdminGuard.error(e);
    }
}
