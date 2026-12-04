package ai.genesisbrands.fulfilment.templates;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import ai.genesisbrands.fulfilment.render.Decorations;
import ai.genesisbrands.fulfilment.routing.PartnerSkus;
import ai.genesisbrands.fulfilment.routing.PartnerVariants;
import ai.genesisbrands.fulfilment.routing.PartnerVariants.Variant;
import ai.genesisbrands.platform.print.PartnerCatalogue;
import ai.genesisbrands.platform.print.PartnerVariant;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintPartnerException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "Colours from partners" for one template, under
 * {@code /api/admin/fulfilment/templates/{id}/partner-variants}. Admin only.
 * <ul>
 *   <li>{@code GET}: the partners (configured, can list colours, SKU, stored variant count), the
 *       template's colours and sizes, and the stored variants.</li>
 *   <li>{@code GET /catalogues?partner=}: the partner's catalogues (Gelato), to pick one by hand.</li>
 *   <li>{@code POST /fetch {partner, catalogue?, sku?}}: asks the partner which colours and sizes it
 *       makes for the template's SKU, mapped onto our option keys with suggested swatches. Saves nothing.</li>
 *   <li>{@code PUT {partner, variants, colours, sizes?}}: saves the colours clients may pick (the
 *       template's {@code optionsSchema.colours}, and sizes when given) and that partner's variants,
 *       keeping only variants of a saved colour and size.</li>
 * </ul>
 * A partner error is a 502 carrying the partner's message.
 */
@RestController
@RequestMapping("/api/admin/fulfilment/templates/{id}/partner-variants")
public class PartnerVariantAdminController {

    static final int MAX_VARIANTS = 2000;
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{1,60}");
    private static final Pattern HEX = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final Pattern COUNTRY = Pattern.compile("[A-Z]{2}");

    public record PartnerView(String id, String name, boolean configured, boolean listsVariants, String sku, int stored) {}

    public record Choice(String key, String label, String hex) {}

    /** {@code decoration}: a decoration with SKUs of its own (DTF on a hat), to fetch for its SKU instead. */
    public record FetchBody(String partner, String catalogue, String sku, String decoration) {
        public FetchBody(String partner, String catalogue, String sku) {
            this(partner, catalogue, sku, null);
        }
    }

    /** A decoration with SKUs of its own: its partners' SKUs and stored variant counts. */
    public record DecorationView(String key, String label, String method, Map<String, String> partnerSkus,
                                 Map<String, Integer> stored) {}

    public record FetchedColour(String key, String label, String hex, String partnerLabel, List<String> sizes,
                                int countries, int variants) {}

    public record Fetched(String partner, String sku, List<FetchedColour> colours, List<Choice> sizes, List<Variant> variants) {}

    /**
     * {@code decoration}: save the variants for that decoration ({@code <partner>@<decoration>});
     * the template's colours and sizes are then left as they are, and only variants of them are kept.
     */
    public record SaveBody(String partner, List<Variant> variants, List<Choice> colours, List<Choice> sizes, String decoration) {
        public SaveBody(String partner, List<Variant> variants, List<Choice> colours, List<Choice> sizes) {
            this(partner, variants, colours, sizes, null);
        }
    }

    private final PrintTemplateRepository templates;
    private final ObjectProvider<PrintPartner> partners;
    private final CommerceAdminGuard admin;
    private final ObjectMapper json = new ObjectMapper();

    public PartnerVariantAdminController(PrintTemplateRepository templates, ObjectProvider<PrintPartner> partners,
                                         CommerceAdminGuard admin) {
        this.templates = templates;
        this.partners = partners;
        this.admin = admin;
    }

    @GetMapping
    public Map<String, Object> get(@PathVariable String id, HttpServletRequest req) {
        admin.require(req);
        PrintTemplate t = find(id);
        Map<String, List<Variant>> stored = PartnerVariants.read(t);
        List<PartnerView> list = partners.orderedStream()
            .map(p -> new PartnerView(p.partnerId(), p.displayName(), p.configured(), p.listsVariants(),
                PartnerSkus.skuFor(t, p.partnerId()).orElse(null),
                stored.getOrDefault(p.partnerId(), List.of()).size()))
            .toList();
        JsonNode schema = schema(t);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("partners", list);
        out.put("colours", choices(schema, "colours"));
        out.put("sizes", choices(schema, "sizes"));
        out.put("variants", stored);
        out.put("decorations", decorationViews(t, stored));
        return out;
    }

    /** The decorations that name SKUs of their own (the default decoration uses the template's). */
    static List<DecorationView> decorationViews(PrintTemplate t, Map<String, List<Variant>> stored) {
        List<DecorationView> out = new ArrayList<>();
        List<Decorations.Option> all = Decorations.offered(t.getPrintSpecJson());
        for (int i = 1; i < all.size(); i++) {
            Decorations.Option o = all.get(i);
            if (o.partnerSkus().isEmpty()) continue;
            Map<String, Integer> counts = new LinkedHashMap<>();
            o.partnerSkus().keySet().forEach(pid ->
                counts.put(pid, stored.getOrDefault(PartnerVariants.key(pid, o.key()), List.of()).size()));
            out.add(new DecorationView(o.key(), o.label(), o.method(), o.partnerSkus(), counts));
        }
        return out;
    }

    /** A decoration with SKUs of its own, or null for the template's own SKUs. */
    private static Decorations.Option ownSkus(PrintTemplate t, String decoration) {
        if (decoration == null || decoration.isBlank()) return null;
        Decorations.Option o = Decorations.find(t.getPrintSpecJson(), decoration.trim())
            .orElseThrow(() -> bad("This template does not offer the decoration '" + decoration + "'."));
        if (Decorations.isDefault(t.getPrintSpecJson(), o.key()) || o.partnerSkus().isEmpty()) return null;
        return o;
    }

    @GetMapping("/catalogues")
    public List<PartnerCatalogue> catalogues(@PathVariable String id, @RequestParam String partner, HttpServletRequest req) {
        admin.require(req);
        find(id);
        return partner(partner).catalogues();
    }

    @PostMapping("/fetch")
    public Fetched fetch(@PathVariable String id, @RequestBody FetchBody body, HttpServletRequest req) {
        admin.require(req);
        PrintTemplate t = find(id);
        PrintPartner p = partner(body == null ? null : body.partner());
        if (!p.listsVariants()) throw bad(p.displayName() + " cannot list colours and sizes.");
        Decorations.Option own = ownSkus(t, body.decoration());
        String sku = body.sku() != null && !body.sku().isBlank() ? body.sku().trim()
            : own != null ? java.util.Optional.ofNullable(own.partnerSkus().get(p.partnerId())).orElseThrow(() ->
                bad("The decoration '" + own.label() + "' has no " + p.displayName() + " SKU (print spec decorations)."))
            : PartnerSkus.skuFor(t, p.partnerId()).orElseThrow(() ->
                bad("Set a " + p.displayName() + " SKU for this template first (Partner SKUs)."));
        String catalogue = body.catalogue() == null || body.catalogue().isBlank() ? null : body.catalogue().trim();
        return map(p.partnerId(), sku, p.variants(sku, catalogue), schema(t));
    }

    @PutMapping
    public Map<String, Object> save(@PathVariable String id, @RequestBody SaveBody body, HttpServletRequest req) {
        admin.require(req);
        PrintTemplate t = find(id);
        if (body == null || body.partner() == null) throw bad("Choose a partner.");
        PrintPartner p = partner(body.partner());
        List<String> errors = validate(body);
        if (!errors.isEmpty()) throw bad(String.join(" ", errors));
        Decorations.Option own = ownSkus(t, body.decoration());
        if (own != null) {
            if (!own.partnerSkus().containsKey(p.partnerId())) {
                throw bad("The decoration '" + own.label() + "' has no " + p.displayName() + " SKU.");
            }
            // The decoration's own variants: the template's colours and sizes stay as they are.
            JsonNode current = schema(t);
            Set<String> sold = keys(body.colours());
            sold.retainAll(keys(choices(current, "colours")));
            List<Variant> kept = keep(body.variants(), sold, keys(choices(current, "sizes")));
            t.setPartnerVariantsJson(PartnerVariants.with(t, PartnerVariants.key(p.partnerId(), own.key()), kept));
            templates.save(t);
            return get(id, req);
        }

        ObjectNode schema = schema(t).deepCopy();
        schema.set("colours", toArray(body.colours(), true));
        if (body.sizes() != null) {
            if (body.sizes().isEmpty()) schema.remove("sizes");
            else schema.set("sizes", toArray(body.sizes(), false));
        }
        if (body.colours().isEmpty()) schema.remove("colours");
        String schemaText;
        try {
            schemaText = json.writeValueAsString(schema);
        } catch (Exception e) {
            throw bad("Could not write the options.");
        }
        List<String> schemaErrors = TemplateSpecValidator.validateOptionsSchema(schemaText);
        if (!schemaErrors.isEmpty()) throw bad(String.join(" ", schemaErrors));

        Set<String> colourKeys = keys(body.colours());
        Set<String> sizeKeys = keys(choices(schema, "sizes"));
        List<Variant> kept = keep(body.variants(), colourKeys, sizeKeys);
        t.setOptionsSchemaJson(schemaText);
        t.setPartnerVariantsJson(PartnerVariants.with(t, p.partnerId(), kept));
        templates.save(t);
        return get(id, req);
    }

    // ------------------------------------------------------------ mapping

    /** Maps a partner's variants onto the template's colour and size keys, suggesting a swatch per colour. */
    static Fetched map(String partnerId, String sku, List<PartnerVariant> found, JsonNode schema) {
        List<Choice> ourColours = choices(schema, "colours");
        List<Choice> ourSizes = choices(schema, "sizes");
        Map<String, FetchedColour> colours = new LinkedHashMap<>();
        Map<String, Set<String>> colourSizes = new LinkedHashMap<>();
        Map<String, Set<String>> colourCountries = new LinkedHashMap<>();
        Map<String, Integer> colourCount = new LinkedHashMap<>();
        Map<String, Choice> sizes = new LinkedHashMap<>();
        List<Variant> variants = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        String onlySize = onlySizeKey(ourSizes, found);
        for (PartnerVariant v : found) {
            String colourKey = match(ourColours, v.colourKey(), v.colourLabel());
            String sizeKey = onlySize != null && (v.sizeKey() != null || v.sizeLabel() != null) ? onlySize
                : matchSize(ourSizes, v.sizeKey(), v.sizeLabel());
            if (sizeKey != null) {
                sizes.putIfAbsent(sizeKey, new Choice(sizeKey, label(ourSizes, sizeKey, v.sizeLabel()), null));
            }
            String dedupe = v.sku() + "|" + colourKey + "|" + sizeKey + "|" + v.options();
            if (!seen.add(dedupe)) continue;
            variants.add(new Variant(v.sku(), colourKey, sizeKey, v.options(), v.countries()));
            if (colourKey == null) continue;
            String label = label(ourColours, colourKey, v.colourLabel());
            String hex = ourColours.stream().filter(c -> c.key().equals(colourKey)).map(Choice::hex)
                .filter(h -> h != null && HEX.matcher(h).matches()).findFirst()
                .orElseGet(() -> ColourSwatches.hex(v.colourLabel() != null ? v.colourLabel() : v.colourKey()));
            colours.putIfAbsent(colourKey, new FetchedColour(colourKey, label, hex,
                v.colourLabel() != null ? v.colourLabel() : v.colourKey(), List.of(), 0, 0));
            if (sizeKey != null) colourSizes.computeIfAbsent(colourKey, k -> new LinkedHashSet<>()).add(sizeKey);
            colourCountries.computeIfAbsent(colourKey, k -> new LinkedHashSet<>()).addAll(v.countries());
            colourCount.merge(colourKey, 1, Integer::sum);
        }
        List<FetchedColour> out = colours.values().stream()
            .map(c -> new FetchedColour(c.key(), c.label(), c.hex(), c.partnerLabel(),
                List.copyOf(colourSizes.getOrDefault(c.key(), Set.of())),
                colourCountries.getOrDefault(c.key(), Set.of()).size(), colourCount.getOrDefault(c.key(), 0)))
            .toList();
        return new Fetched(partnerId, sku, out, List.copyOf(sizes.values()), variants);
    }

    /** Our existing key when the partner's value or label matches one, else a key made from its label. */
    private static String match(List<Choice> ours, String partnerKey, String partnerLabel) {
        String label = partnerLabel != null && !partnerLabel.isBlank() ? partnerLabel : partnerKey;
        if (label == null || label.isBlank()) return null;
        String slug = ColourSwatches.key(label);
        String keySlug = ColourSwatches.key(partnerKey);
        for (Choice c : ours) {
            if (c.key().equalsIgnoreCase(label) || c.key().equals(slug) || (keySlug != null && c.key().equals(keySlug))
                || (c.label() != null && c.label().equalsIgnoreCase(label.trim()))) {
                return c.key();
            }
        }
        return slug;
    }

    /**
     * Our size key for a partner size. Compares letters and digits only, case-blind, over our key
     * and label against the partner's key and label, with the usual aliases (small = S, medium = M,
     * extra large = XL, 2XL = XXL, one size = OSFA). Falls back to a key made from the partner's label.
     */
    static String matchSize(List<Choice> ours, String partnerKey, String partnerLabel) {
        Set<String> theirs = new LinkedHashSet<>();
        for (String t : new String[] {partnerKey, partnerLabel}) {
            String n = sizeForm(t);
            if (n != null) theirs.add(n);
        }
        for (Choice c : ours) {
            for (String o : new String[] {c.key(), c.label()}) {
                String n = sizeForm(o);
                if (n != null && theirs.contains(n)) return c.key();
            }
        }
        return match(ours, partnerKey, partnerLabel);
    }

    /** When the template sells exactly one size and the partner makes exactly one, they are the same size. */
    private static String onlySizeKey(List<Choice> ours, List<PartnerVariant> found) {
        if (ours.size() != 1) return null;
        Set<String> distinct = new LinkedHashSet<>();
        for (PartnerVariant v : found) {
            if (v.sizeKey() != null || v.sizeLabel() != null) distinct.add(v.sizeKey() + "|" + v.sizeLabel());
        }
        return distinct.size() == 1 ? ours.get(0).key() : null;
    }

    private static final Map<String, String> SIZE_ALIASES = Map.ofEntries(
        Map.entry("xsmall", "xs"), Map.entry("extrasmall", "xs"), Map.entry("small", "s"),
        Map.entry("medium", "m"), Map.entry("large", "l"), Map.entry("xlarge", "xl"), Map.entry("extralarge", "xl"),
        Map.entry("xxlarge", "2xl"), Map.entry("xxl", "2xl"), Map.entry("2xlarge", "2xl"), Map.entry("extraextralarge", "2xl"),
        Map.entry("xxxlarge", "3xl"), Map.entry("xxxl", "3xl"), Map.entry("3xlarge", "3xl"),
        Map.entry("xxxxl", "4xl"), Map.entry("4xlarge", "4xl"), Map.entry("xxxxxl", "5xl"), Map.entry("5xlarge", "5xl"),
        Map.entry("onesize", "onesize"), Map.entry("osfa", "onesize"), Map.entry("onesizefitsall", "onesize"),
        Map.entry("sm", "s-m"), Map.entry("lxl", "l-xl"));

    /** Letters and digits only, lower case, with size aliases applied; null when nothing is left. */
    private static String sizeForm(String text) {
        if (text == null) return null;
        String n = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (n.isEmpty()) return null;
        return SIZE_ALIASES.getOrDefault(n, n);
    }

    private static String label(List<Choice> ours, String key, String partnerLabel) {
        for (Choice c : ours) if (c.key().equals(key) && c.label() != null && !c.label().isBlank()) return c.label();
        if (partnerLabel == null || partnerLabel.isBlank()) return key;
        String l = partnerLabel.replace('_', ' ').trim();
        return l.substring(0, 1).toUpperCase(Locale.ROOT) + l.substring(1);
    }

    static List<String> validate(SaveBody body) {
        List<String> errors = new ArrayList<>();
        if (body.colours() == null) {
            errors.add("Send the colours to sell (an empty list sells none).");
            return errors;
        }
        Set<String> keys = new LinkedHashSet<>();
        for (Choice c : body.colours()) {
            if (c == null || c.key() == null || !KEY.matcher(c.key()).matches()) { errors.add("Each colour needs a key of letters, digits, - or _."); continue; }
            if (!keys.add(c.key())) errors.add("Colour '" + c.key() + "' is listed twice.");
            if (c.label() == null || c.label().isBlank() || c.label().length() > 80) errors.add("Colour '" + c.key() + "' needs a name.");
            if (c.hex() == null || !HEX.matcher(c.hex()).matches()) errors.add("Colour '" + c.key() + "' needs a swatch like #1f2a44.");
        }
        if (body.sizes() != null) {
            Set<String> sizeKeys = new LinkedHashSet<>();
            for (Choice s : body.sizes()) {
                if (s == null || s.key() == null || !KEY.matcher(s.key()).matches()) { errors.add("Each size needs a key of letters, digits, - or _."); continue; }
                if (!sizeKeys.add(s.key())) errors.add("Size '" + s.key() + "' is listed twice.");
                if (s.label() == null || s.label().isBlank()) errors.add("Size '" + s.key() + "' needs a name.");
            }
        }
        List<Variant> variants = body.variants() == null ? List.of() : body.variants();
        if (variants.size() > MAX_VARIANTS) errors.add("At most " + MAX_VARIANTS + " variants per partner.");
        for (Variant v : variants) {
            if (v == null || v.sku() == null || v.sku().isBlank() || v.sku().length() > 200) { errors.add("Every variant needs a SKU."); break; }
            if (v.countries().stream().anyMatch(c -> c == null || !COUNTRY.matcher(c).matches())) {
                errors.add("Variant " + v.sku() + " has a country that is not a two-letter code."); break;
            }
        }
        return errors;
    }

    /** Variants of a sold colour (or none) and a sold size (or none, or when the template has no sizes). */
    static List<Variant> keep(List<Variant> variants, Set<String> colours, Set<String> sizes) {
        if (variants == null) return List.of();
        return variants.stream()
            .filter(v -> v.colour() == null ? colours.isEmpty() : colours.contains(v.colour()))
            .filter(v -> v.size() == null || sizes.isEmpty() || sizes.contains(v.size()))
            .toList();
    }

    // ------------------------------------------------------------ helpers

    private static List<Choice> choices(JsonNode schema, String list) {
        List<Choice> out = new ArrayList<>();
        JsonNode arr = schema.get(list);
        if (arr == null || !arr.isArray()) return out;
        for (JsonNode o : arr) {
            String key = o.path("key").asText("");
            if (key.isBlank()) continue;
            out.add(new Choice(key, o.path("label").asText(key), o.hasNonNull("hex") ? o.get("hex").asText() : null));
        }
        return out;
    }

    private ArrayNode toArray(List<Choice> list, boolean withHex) {
        ArrayNode arr = json.createArrayNode();
        for (Choice c : list) {
            ObjectNode o = arr.addObject();
            o.put("key", c.key());
            o.put("label", c.label().trim());
            if (withHex) o.put("hex", c.hex().toLowerCase(Locale.ROOT));
        }
        return arr;
    }

    private static Set<String> keys(List<Choice> list) {
        Set<String> out = new LinkedHashSet<>();
        for (Choice c : list) out.add(c.key());
        return out;
    }

    private ObjectNode schema(PrintTemplate t) {
        try {
            String text = t.getOptionsSchemaJson();
            JsonNode n = text == null || text.isBlank() ? null : json.readTree(text);
            return n instanceof ObjectNode o ? o : json.createObjectNode();
        } catch (Exception e) {
            return json.createObjectNode();
        }
    }

    private PrintPartner partner(String id) {
        if (id == null || id.isBlank()) throw bad("Choose a partner.");
        return partners.orderedStream().filter(p -> p.partnerId().equals(id)).findFirst()
            .orElseThrow(() -> bad("Unknown partner '" + id + "'."));
    }

    private PrintTemplate find(String id) {
        return templates.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Template not found"));
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(PrintPartnerException.class)
    public ResponseEntity<Map<String, String>> partnerFailed(PrintPartnerException e) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("message", String.valueOf(e.getMessage())));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> refused(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", String.valueOf(e.getReason())));
    }
}
