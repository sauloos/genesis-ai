package ai.genesisbrands.fulfilment.pricing;

import ai.genesisbrands.fulfilment.PricingRule;
import ai.genesisbrands.fulfilment.PricingRuleRepository;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import ai.genesisbrands.fulfilment.templates.TemplateSpecValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Admin CRUD for {@link PricingRule}s under {@code /api/admin/fulfilment/pricing}.
 * <ul>
 *   <li>{@code GET /rules}: every rule. {@code PUT /rules/{scope}/{scopeKey}}: create or replace.
 *       {@code DELETE /rules/{scope}/{scopeKey}}.</li>
 *   <li>Scope {@code CATEGORY}, key = template category or {@code *} (default): markupPercent,
 *       handlingFees ({@code {"USD":3,"GBP":3}}), minMargin ({@code {"USD":8,"GBP":6}}),
 *       minGrossMarginPercent, rushPercent, volumeTiers ({@code [{"minQty":100,"discountPercent":5}]}).</li>
 *   <li>Scope {@code TIER}, key = subscription tier key: discountPercent.</li>
 *   <li>Scope {@code SETTINGS}, key {@code general}: settings
 *       ({@code {"defaultCurrency":"USD","currencyByCountry":{"GB":"GBP"},"quoteTtlMinutes":30,
 *       "estimatedShipping":{"USD":6,"GBP":5}}}).</li>
 *   <li>{@code POST /preview}: {@code {templateId, quantity, country, tierKey, rush}} shows the
 *       price maths, cost and margin from the template's base cost estimate. Admin-only.</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/admin/fulfilment/pricing")
public class PricingAdminController {

    private static final Set<String> SCOPES = Set.of(PricingRule.SCOPE_CATEGORY, PricingRule.SCOPE_TIER, PricingRule.SCOPE_SETTINGS);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Request and response body of a rule; fields that do not apply to the scope stay null. */
    public record RuleBody(String id, String scope, String scopeKey, BigDecimal markupPercent,
                           JsonNode handlingFees, JsonNode minMargin, BigDecimal minGrossMarginPercent,
                           BigDecimal rushPercent, JsonNode volumeTiers, BigDecimal discountPercent,
                           JsonNode settings, Boolean active) {}

    /** Request of the admin price preview. */
    public record PreviewRequest(String templateId, Integer quantity, String country, String tierKey, Boolean rush) {}

    private final PricingRuleRepository rules;
    private final PrintTemplateRepository templates;
    private final PricingServiceImpl pricing;
    private final CommerceAdminGuard admin;
    private final ObjectMapper json = new ObjectMapper();

    public PricingAdminController(PricingRuleRepository rules, PrintTemplateRepository templates,
                                  PricingServiceImpl pricing, CommerceAdminGuard admin) {
        this.rules = rules;
        this.templates = templates;
        this.pricing = pricing;
        this.admin = admin;
    }

    @GetMapping("/rules")
    public List<RuleBody> list(HttpServletRequest req) {
        admin.require(req);
        return rules.findAll().stream()
            .sorted(Comparator.comparing(PricingRule::getScope).thenComparing(PricingRule::getScopeKey))
            .map(this::toBody).toList();
    }

    @PutMapping("/rules/{scope}/{scopeKey}")
    public RuleBody upsert(@PathVariable String scope, @PathVariable String scopeKey, @RequestBody RuleBody b,
                           HttpServletRequest req) {
        admin.require(req);
        String sc = scope.toUpperCase(Locale.ROOT);
        if (!SCOPES.contains(sc)) throw bad("scope must be one of " + SCOPES);
        if (!scopeKey.matches("[A-Za-z0-9*_.-]{1,60}")) throw bad("scopeKey must be letters, digits, * . _ -");
        List<String> errs = new ArrayList<>();
        percent(b.markupPercent(), "markupPercent", 1000, errs);
        percent(b.minGrossMarginPercent(), "minGrossMarginPercent", 1000, errs);
        percent(b.rushPercent(), "rushPercent", 1000, errs);
        percent(b.discountPercent(), "discountPercent", 100, errs);
        errs.addAll(TemplateSpecValidator.validateCurrencyMap(text(b.handlingFees()), "handlingFees"));
        errs.addAll(TemplateSpecValidator.validateCurrencyMap(text(b.minMargin()), "minMargin"));
        volumeTiers(b.volumeTiers(), errs);
        if (b.settings() != null && !b.settings().isNull() && !b.settings().isObject()) errs.add("settings: must be an object");
        if (!errs.isEmpty()) throw new Invalid(errs);

        PricingRule r = rules.findByScopeAndScopeKey(sc, scopeKey).orElseGet(PricingRule::new);
        r.setScope(sc);
        r.setScopeKey(scopeKey);
        r.setMarkupPercent(b.markupPercent());
        r.setHandlingFeesJson(text(b.handlingFees()));
        r.setMinMarginJson(text(b.minMargin()));
        r.setMinGrossMarginPercent(b.minGrossMarginPercent());
        r.setRushPercent(b.rushPercent());
        r.setVolumeTiersJson(text(b.volumeTiers()));
        r.setDiscountPercent(b.discountPercent());
        r.setSettingsJson(text(b.settings()));
        r.setActive(b.active() == null || b.active());
        return toBody(rules.save(r));
    }

    @DeleteMapping("/rules/{scope}/{scopeKey}")
    public Map<String, String> delete(@PathVariable String scope, @PathVariable String scopeKey, HttpServletRequest req) {
        admin.require(req);
        rules.delete(rules.findByScopeAndScopeKey(scope.toUpperCase(Locale.ROOT), scopeKey)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such rule")));
        return Map.of("status", "deleted");
    }

    @PostMapping("/preview")
    public PricingServiceImpl.Preview preview(@RequestBody PreviewRequest b, HttpServletRequest req) {
        admin.require(req);
        var template = templates.findById(b.templateId() == null ? "" : b.templateId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown template"));
        try {
            return pricing.preview(template, b.quantity() == null ? 1 : b.quantity(), b.country(), b.tierKey(),
                Boolean.TRUE.equals(b.rush()));
        } catch (IllegalArgumentException e) {
            throw bad(e.getMessage());
        }
    }

    private static void percent(BigDecimal v, String name, int max, List<String> errs) {
        if (v != null && (v.signum() < 0 || v.compareTo(BigDecimal.valueOf(max)) > 0)) {
            errs.add(name + ": must be between 0 and " + max);
        }
    }

    private static void volumeTiers(JsonNode n, List<String> errs) {
        if (n == null || n.isNull()) return;
        if (!n.isArray()) { errs.add("volumeTiers: must be a list of {minQty, discountPercent}"); return; }
        for (int i = 0; i < n.size(); i++) {
            JsonNode t = n.get(i);
            if (!t.path("minQty").isInt() || t.path("minQty").asInt() < 2) errs.add("volumeTiers[" + i + "].minQty: whole number >= 2");
            double d = t.path("discountPercent").asDouble(-1);
            if (!t.path("discountPercent").isNumber() || d < 0 || d > HUNDRED.doubleValue()) {
                errs.add("volumeTiers[" + i + "].discountPercent: number from 0 to 100");
            }
        }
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

    private RuleBody toBody(PricingRule r) {
        return new RuleBody(r.getId(), r.getScope(), r.getScopeKey(), r.getMarkupPercent(), parse(r.getHandlingFeesJson()),
            parse(r.getMinMarginJson()), r.getMinGrossMarginPercent(), r.getRushPercent(), parse(r.getVolumeTiersJson()),
            r.getDiscountPercent(), parse(r.getSettingsJson()), r.isActive());
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static final class Invalid extends RuntimeException {
        final transient List<String> errors;

        Invalid(List<String> errors) {
            super("The rule has " + errors.size() + " problem(s)");
            this.errors = errors;
        }
    }

    @ExceptionHandler(Invalid.class)
    public ResponseEntity<Map<String, Object>> invalid(Invalid e) {
        return ResponseEntity.badRequest().body(Map.of("message", e.getMessage(), "errors", e.errors));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> refused(ResponseStatusException e) {
        return CommerceAdminGuard.error(e);
    }
}
