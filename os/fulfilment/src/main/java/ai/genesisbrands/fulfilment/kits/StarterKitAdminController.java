package ai.genesisbrands.fulfilment.kits;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.StarterKit;
import ai.genesisbrands.fulfilment.StarterKitItem;
import ai.genesisbrands.fulfilment.StarterKitItemRepository;
import ai.genesisbrands.fulfilment.StarterKitRepository;
import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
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
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Admin CRUD for starter kits under {@code /api/admin/fulfilment/kits}.
 * <ul>
 *   <li>{@code GET /}, {@code GET /{id}}, {@code POST /}, {@code PUT /{id}}, {@code DELETE /{id}}
 *       (deletes its items and application records), {@code POST /{id}/active} {@code {"active":true}}.
 *       Kit body: name, description, active, packageCodes (list of codes such as
 *       {@code package.basic}).</li>
 *   <li>Items: {@code POST /{id}/items}, {@code PUT /{id}/items/{itemId}},
 *       {@code DELETE /{id}/items/{itemId}}. Item body: templateId, agentId (optional override),
 *       kind {@code DIGITAL|DRAFT}, freeQty (DRAFT only), sectorTags, sortOrder.</li>
 *   <li>{@code GET /{id}/preview?sector=cafe}: the items a client in that sector would get.
 *       An item with no sector tags applies to every sector. The tenant's {@code StarterKitSelector}
 *       decides for real clients; this is the generic rule only. Without {@code sector}, all items.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/admin/fulfilment/kits")
public class StarterKitAdminController {

    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};

    /** A kit with its items. */
    public record KitBody(String id, String name, String description, Boolean active, List<String> packageCodes,
                          List<ItemBody> items, PrintCredit printCredit) {}

    /**
     * Print credit a client holding one of the kit's codes receives. {@code amount} 0 turns it off;
     * {@code cadence} is ONCE or MONTHLY; {@code expiresMonths} 0 means it never expires (for
     * MONTHLY, 1 = that month only).
     */
    public record PrintCredit(BigDecimal amount, String currency, String cadence, Integer expiresMonths) {}

    /** A kit item; {@code templateName} and {@code category} are filled on read. */
    public record ItemBody(String id, String templateId, String templateName, String category, String agentId,
                           String kind, Integer freeQty, List<String> sectorTags, Integer sortOrder) {}

    private final StarterKitRepository kits;
    private final StarterKitItemRepository items;
    private final StarterKitApplicationRepository applications;
    private final PrintTemplateRepository templates;
    private final CommerceAdminGuard admin;
    private final ObjectMapper json = new ObjectMapper();

    /** Re-applies kits for a client; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.StarterKitTrigger trigger;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setTrigger(ai.genesisbrands.fulfilment.StarterKitTrigger trigger) {
        this.trigger = trigger;
    }

    /** One kit item as delivered to a client. */
    public record ApplicationView(String kitId, String itemId, String templateName, String kind, String status,
                                  String resourceId, String assetId, String error, java.time.Instant updatedAt) {}

    public StarterKitAdminController(StarterKitRepository kits, StarterKitItemRepository items,
                                     StarterKitApplicationRepository applications, PrintTemplateRepository templates,
                                     CommerceAdminGuard admin) {
        this.kits = kits;
        this.items = items;
        this.applications = applications;
        this.templates = templates;
        this.admin = admin;
    }

    @GetMapping
    public List<KitBody> list(HttpServletRequest req) {
        admin.require(req);
        return kits.findAll().stream().sorted((a, b) -> a.getName().compareToIgnoreCase(b.getName())).map(this::toBody).toList();
    }

    @GetMapping("/{id}")
    public KitBody get(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        return toBody(findKit(id));
    }

    @PostMapping
    public KitBody create(@RequestBody KitBody b, HttpServletRequest req) {
        admin.require(req);
        StarterKit k = new StarterKit();
        applyKit(k, b, true);
        return toBody(kits.save(k));
    }

    @PutMapping("/{id}")
    public KitBody update(@PathVariable String id, @RequestBody KitBody b, HttpServletRequest req) {
        admin.require(req);
        StarterKit k = findKit(id);
        applyKit(k, b, false);
        return toBody(kits.save(k));
    }

    @DeleteMapping("/{id}")
    @Transactional
    public Map<String, String> delete(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        StarterKit k = findKit(id);
        items.deleteAll(items.findByKitIdOrderBySortOrderAsc(id));
        applications.deleteByKitId(id);
        kits.delete(k);
        return Map.of("status", "deleted");
    }

    /** What a kit delivered to one client, item by item, with any failure. */
    @GetMapping("/{id}/applications")
    public List<ApplicationView> applications(@PathVariable String id, @RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        Map<String, String> names = new java.util.HashMap<>();
        items.findByKitIdOrderBySortOrderAsc(id).forEach(i -> names.put(i.getId(),
            templates.findById(i.getTemplateId()).map(PrintTemplate::getName).orElse(i.getTemplateId())));
        return applications.findByClientRefAndKitId(clientRef.trim(), id).stream()
            .map(a -> new ApplicationView(a.getKitId(), a.getItemId(), names.get(a.getItemId()), a.getKind(), a.getStatus(),
                a.getResourceId(), a.getAssetId(), a.getError(), a.getUpdatedAt()))
            .toList();
    }

    /**
     * Applies a kit to one client again, in the background: items already delivered are kept and
     * only missing or failed ones are made (AI cost for each design made).
     */
    @PostMapping("/{id}/apply")
    public Map<String, Object> apply(@PathVariable String id, @RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        findKit(id);
        if (trigger == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Kits cannot be applied here");
        trigger.applyKit(clientRef.trim(), id);
        return Map.of("status", "started");
    }

    /**
     * Makes one delivered DIGITAL item of a kit again for one client, in the background (AI cost
     * for one design). The earlier asset is archived once the new one is made.
     */
    @PostMapping("/{id}/items/{itemId}/remake")
    public Map<String, Object> remakeItem(@PathVariable String id, @PathVariable String itemId,
                                          @RequestParam String clientRef, HttpServletRequest req) {
        admin.require(req);
        findKit(id);
        if (trigger == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Kits cannot be applied here");
        trigger.remakeKitItem(clientRef.trim(), id, itemId);
        return Map.of("status", "started");
    }

    @PostMapping("/{id}/active")
    public KitBody setActive(@PathVariable String id, @RequestBody Map<String, Boolean> body, HttpServletRequest req) {
        admin.require(req);
        StarterKit k = findKit(id);
        k.setActive(Boolean.TRUE.equals(body.get("active")));
        return toBody(kits.save(k));
    }

    @PostMapping("/{id}/items")
    public KitBody addItem(@PathVariable String id, @RequestBody ItemBody b, HttpServletRequest req) {
        admin.require(req);
        findKit(id);
        StarterKitItem item = new StarterKitItem();
        item.setKitId(id);
        item.setSortOrder(b.sortOrder() != null ? b.sortOrder() : items.findByKitIdOrderBySortOrderAsc(id).size() * 10 + 10);
        applyItem(item, b);
        items.save(item);
        return toBody(findKit(id));
    }

    @PutMapping("/{id}/items/{itemId}")
    public KitBody updateItem(@PathVariable String id, @PathVariable String itemId, @RequestBody ItemBody b,
                              HttpServletRequest req) {
        admin.require(req);
        StarterKitItem item = findItem(id, itemId);
        if (b.sortOrder() != null) item.setSortOrder(b.sortOrder());
        applyItem(item, b);
        items.save(item);
        return toBody(findKit(id));
    }

    @DeleteMapping("/{id}/items/{itemId}")
    public KitBody deleteItem(@PathVariable String id, @PathVariable String itemId, HttpServletRequest req) {
        admin.require(req);
        items.delete(findItem(id, itemId));
        return toBody(findKit(id));
    }

    @GetMapping("/{id}/preview")
    public List<ItemBody> preview(@PathVariable String id, @RequestParam(required = false) String sector,
                                  HttpServletRequest req) {
        admin.require(req);
        findKit(id);
        String s = sector == null ? "" : sector.trim().toLowerCase();
        return items.findByKitIdOrderBySortOrderAsc(id).stream()
            .filter(i -> {
                if (s.isEmpty()) return true;
                List<String> tags = strings(i.getSectorTagsJson());
                return tags.isEmpty() || tags.stream().anyMatch(t -> t.equalsIgnoreCase(s));
            })
            .map(this::toItem).toList();
    }

    private void applyKit(StarterKit k, KitBody b, boolean creating) {
        if (creating || b.name() != null) {
            if (b.name() == null || b.name().isBlank()) throw bad("name is required");
            k.setName(b.name().trim());
        }
        if (b.description() != null) k.setDescription(b.description());
        if (b.active() != null) k.setActive(b.active());
        if (b.packageCodes() != null) {
            List<String> codes = b.packageCodes().stream().map(String::trim).filter(c -> !c.isEmpty()).distinct().toList();
            if (codes.stream().anyMatch(c -> !c.matches("[A-Za-z0-9._-]{1,80}"))) throw bad("Package codes use letters, digits, . _ -");
            k.setPackageCodesJson(write(codes));
        }
        PrintCredit pc = b.printCredit();
        if (pc != null) {
            BigDecimal amount = pc.amount() == null ? BigDecimal.ZERO : pc.amount();
            if (amount.signum() < 0 || amount.compareTo(new BigDecimal("100000")) > 0) throw bad("Print credit must be between 0 and 100000");
            String cur = pc.currency() == null || pc.currency().isBlank() ? "USD" : pc.currency().trim().toUpperCase(Locale.ROOT);
            if (!cur.matches("[A-Z]{3}")) throw bad("Currency is a 3-letter code such as USD");
            String cadence = pc.cadence() == null || pc.cadence().isBlank() ? StarterKit.CADENCE_ONCE : pc.cadence().trim().toUpperCase(Locale.ROOT);
            if (!StarterKit.CADENCE_ONCE.equals(cadence) && !StarterKit.CADENCE_MONTHLY.equals(cadence)) throw bad("Cadence is ONCE or MONTHLY");
            int months = pc.expiresMonths() == null ? 0 : pc.expiresMonths();
            if (months < 0 || months > 120) throw bad("Expiry is 0 to 120 months");
            k.setPrintCreditAmount(amount.setScale(2, RoundingMode.HALF_UP));
            k.setPrintCreditCurrency(cur);
            k.setPrintCreditCadence(cadence);
            k.setPrintCreditExpiresMonths(months);
        }
    }

    private void applyItem(StarterKitItem item, ItemBody b) {
        if (b.templateId() != null) item.setTemplateId(b.templateId());
        if (item.getTemplateId() == null) throw bad("templateId is required");
        PrintTemplate t = templates.findById(item.getTemplateId()).orElseThrow(() -> bad("Unknown template"));
        if (b.kind() != null) {
            if (!StarterKitItem.DIGITAL.equals(b.kind()) && !StarterKitItem.DRAFT.equals(b.kind())) throw bad("kind must be DIGITAL or DRAFT");
            item.setKind(b.kind());
        }
        if (b.agentId() != null) item.setAgentId(b.agentId().isBlank() ? null : b.agentId().trim());
        if (StarterKitItem.DRAFT.equals(item.getKind()) && t.isDigitalOnly()) throw bad("A digital-only template cannot be a DRAFT print item");
        if (StarterKitItem.DIGITAL.equals(item.getKind()) && item.getAgentId() == null
            && (t.getProducedBy() == null || t.getProducedBy().isBlank())) {
            throw bad("A DIGITAL item needs an agent: set agentId or the template's producedBy");
        }
        if (b.freeQty() != null) {
            if (b.freeQty() < 0) throw bad("freeQty must be 0 or more");
            item.setFreeQty(b.freeQty());
        }
        if (StarterKitItem.DIGITAL.equals(item.getKind()) && item.getFreeQty() != 0) throw bad("freeQty applies to DRAFT print items only");
        if (b.sectorTags() != null) {
            item.setSectorTagsJson(write(b.sectorTags().stream().map(String::trim).filter(x -> !x.isEmpty()).toList()));
        }
    }

    private KitBody toBody(StarterKit k) {
        return new KitBody(k.getId(), k.getName(), k.getDescription(), k.isActive(), strings(k.getPackageCodesJson()),
            items.findByKitIdOrderBySortOrderAsc(k.getId()).stream().map(this::toItem).collect(Collectors.toCollection(ArrayList::new)),
            new PrintCredit(k.getPrintCreditAmount() == null ? BigDecimal.ZERO : k.getPrintCreditAmount(),
                k.getPrintCreditCurrency() == null ? "USD" : k.getPrintCreditCurrency(),
                k.getPrintCreditCadence() == null ? StarterKit.CADENCE_ONCE : k.getPrintCreditCadence(),
                k.getPrintCreditExpiresMonths() == null ? 0 : k.getPrintCreditExpiresMonths()));
    }

    private ItemBody toItem(StarterKitItem i) {
        PrintTemplate t = templates.findById(i.getTemplateId()).orElse(null);
        return new ItemBody(i.getId(), i.getTemplateId(), t == null ? "(deleted template)" : t.getName(),
            t == null ? null : t.getCategory(), i.getAgentId(), i.getKind(), i.getFreeQty(),
            strings(i.getSectorTagsJson()), i.getSortOrder());
    }

    private StarterKit findKit(String id) {
        return kits.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown kit"));
    }

    private StarterKitItem findItem(String kitId, String itemId) {
        return items.findById(itemId).filter(i -> kitId.equals(i.getKitId()))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown kit item"));
    }

    private List<String> strings(String text) {
        if (text == null || text.isBlank()) return List.of();
        try {
            return json.readValue(text, STRINGS);
        } catch (Exception e) {
            return List.of();
        }
    }

    private String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception e) {
            throw bad("Could not store the list");
        }
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> refused(ResponseStatusException e) {
        return CommerceAdminGuard.error(e);
    }
}
