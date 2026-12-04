package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.PrintTemplate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The decorations a template offers the client, when its partners make it more than one way (a
 * hat embroidered or printed with a DTF transfer). Read from the print spec's {@code decorations}:
 * <pre>{@code
 * "decorations": [
 *   { "key": "embroidery", "label": "Embroidered", "method": "embroidery", "threads": 6 },
 *   { "key": "dtf", "label": "Printed transfer (DTF)", "method": "print",
 *     "partnerSkus": { "printify": "1446/99/front_dtf" }, "baseCost": { "USD": 14.5 },
 *     "spec": { "printAreas": [ ... ] } }
 * ]
 * }</pre>
 * The first entry is the default. {@code key} defaults to the method. An entry may carry:
 * <ul>
 *   <li>{@code threads} / {@code engraveTone}: as on the spec itself ({@link Decoration}).</li>
 *   <li>{@code partnerSkus}: the partner SKUs that make this decoration (a Printify position fixes
 *       the method). Only those partners can make it, from variants stored under
 *       {@code <partnerId>@<key>} ("Colours from partners" with that decoration picked). Left out,
 *       the template's own SKUs make it.</li>
 *   <li>{@code baseCost}: the unit cost estimate per currency when no partner quotes.</li>
 *   <li>{@code spec}: print spec keys that differ for this decoration (e.g. its print areas).</li>
 * </ul>
 * The client's pick is the resource option {@code decoration}. {@link #effective} turns the
 * template into one with that decoration resolved, so every reader of {@link Decoration#of} (layout
 * limits, the stitched or flat look, briefs, proofs, mockups) sees the chosen one.
 */
public final class Decorations {

    /** The resource option that holds the client's pick. */
    public static final String OPTION = "decoration";

    private static final ObjectMapper JSON = new ObjectMapper();

    private Decorations() {}

    /** One decoration on offer. */
    public record Option(String key, String label, String method, Integer threads, String engraveTone,
                         Map<String, String> partnerSkus, Map<String, Double> baseCost, JsonNode spec) {
        public Option {
            partnerSkus = partnerSkus == null ? Map.of() : Map.copyOf(partnerSkus);
            baseCost = baseCost == null ? Map.of() : Map.copyOf(baseCost);
        }

        /** The decoration this option makes, for the look and the layout limits. */
        public Decoration decoration() {
            return switch (method) {
                case "embroidery" -> Decoration.embroidery(threads == null ? EmbroideryLook.DEFAULT_THREADS : threads);
                case "engraving" -> Decoration.engraving(engraveTone);
                default -> Decoration.PRINT;
            };
        }
    }

    /** The decorations a print spec offers, default first; empty when it offers none. */
    public static List<Option> offered(String printSpecJson) {
        JsonNode arr = spec(printSpecJson).path("decorations");
        if (!arr.isArray()) return List.of();
        List<Option> out = new ArrayList<>();
        for (JsonNode n : arr) {
            if (!n.isObject()) continue;
            String method = n.path("method").asText("print").toLowerCase(Locale.ROOT);
            if (!List.of("print", "embroidery", "engraving").contains(method)) method = "print";
            String key = n.path("key").asText("").isBlank() ? method : n.path("key").asText().trim();
            if (out.stream().anyMatch(o -> o.key().equals(key))) continue;
            String label = n.path("label").asText("").isBlank() ? key : n.path("label").asText().trim();
            Map<String, String> skus = new LinkedHashMap<>();
            n.path("partnerSkus").fields().forEachRemaining(e -> {
                if (e.getValue().isTextual() && !e.getValue().asText().isBlank()) skus.put(e.getKey(), e.getValue().asText().trim());
            });
            Map<String, Double> cost = new LinkedHashMap<>();
            n.path("baseCost").fields().forEachRemaining(e -> {
                if (e.getValue().isNumber()) cost.put(e.getKey(), e.getValue().asDouble());
            });
            out.add(new Option(key, label, method,
                n.path("threads").isInt() ? n.path("threads").asInt() : null,
                n.path("engraveTone").isTextual() ? n.path("engraveTone").asText() : null,
                skus, cost, n.path("spec").isObject() ? n.get("spec") : null));
        }
        return List.copyOf(out);
    }

    /** True when the client has a real choice: more than one decoration. */
    public static boolean choosable(String printSpecJson) {
        return offered(printSpecJson).size() > 1;
    }

    /** The option with this key, or the default (first) when the key is blank; empty when unknown or none offered. */
    public static Optional<Option> find(String printSpecJson, Object key) {
        List<Option> all = offered(printSpecJson);
        if (all.isEmpty()) return Optional.empty();
        String k = key == null ? "" : String.valueOf(key).trim();
        if (k.isEmpty()) return Optional.of(all.get(0));
        return all.stream().filter(o -> o.key().equals(k)).findFirst();
    }

    /** The default decoration's key, or null when the spec offers none. */
    public static String defaultKey(String printSpecJson) {
        List<Option> all = offered(printSpecJson);
        return all.isEmpty() ? null : all.get(0).key();
    }

    /** True for a blank key or the default's key. */
    public static boolean isDefault(String printSpecJson, Object key) {
        String k = key == null ? "" : String.valueOf(key).trim();
        return k.isEmpty() || k.equals(defaultKey(printSpecJson));
    }

    /**
     * The print spec with this decoration resolved: its method, threads and tone become the spec's
     * own {@code decoration}, {@code threads} and {@code engraveTone}, its {@code spec} keys are
     * laid over the spec, and {@code decorations} is dropped. A spec without decorations, or an
     * unknown key, comes back unchanged (unknown keys are refused when the option is set).
     */
    public static String applyTo(String printSpecJson, Object key) {
        Optional<Option> o = find(printSpecJson, key);
        if (o.isEmpty()) return printSpecJson;
        JsonNode root = spec(printSpecJson);
        if (!(root instanceof ObjectNode obj)) return printSpecJson;
        ObjectNode out = obj.deepCopy();
        Option opt = o.get();
        if (opt.spec() != null) opt.spec().fields().forEachRemaining(e -> {
            if (!e.getKey().equals("decorations")) out.set(e.getKey(), e.getValue().deepCopy());
        });
        out.remove("decorations");
        out.put("decoration", opt.method());
        out.remove("threads");
        out.remove("engraveTone");
        if (opt.threads() != null) out.put("threads", opt.threads());
        if (opt.engraveTone() != null) out.put("engraveTone", opt.engraveTone());
        try {
            return JSON.writeValueAsString(out);
        } catch (Exception e) {
            return printSpecJson;
        }
    }

    /** The decoration a spec makes with this choice (the default for a blank key). */
    public static Decoration of(String printSpecJson, Object key) {
        return Decoration.of(applyTo(printSpecJson, key));
    }

    /**
     * The template as the client's options make it: the same template when it offers no choice of
     * decoration, otherwise a detached copy whose print spec has the chosen decoration resolved.
     * The copy is for rendering and designing only; it is never saved.
     */
    public static PrintTemplate effective(PrintTemplate t, Map<String, ?> options) {
        return effective(t, options == null ? null : options.get(OPTION));
    }

    /** {@link #effective(PrintTemplate, Map)} for one decoration key. */
    public static PrintTemplate effective(PrintTemplate t, Object key) {
        if (t == null || offered(t.getPrintSpecJson()).isEmpty()) return t;
        String spec = applyTo(t.getPrintSpecJson(), key);
        if (Objects.equals(spec, t.getPrintSpecJson())) return t;
        PrintTemplate c = new PrintTemplate();
        c.setId(t.getId());
        c.setName(t.getName());
        c.setCategory(t.getCategory());
        c.setAssetKind(t.getAssetKind());
        c.setSectorTagsJson(t.getSectorTagsJson());
        c.setActive(t.isActive());
        c.setDigitalOnly(t.isDigitalOnly());
        c.setPrintSpecJson(spec);
        c.setOptionsSchemaJson(t.getOptionsSchemaJson());
        c.setMockupsJson(t.getMockupsJson());
        c.setProducedBy(t.getProducedBy());
        c.setPartnerSkusJson(t.getPartnerSkusJson());
        c.setPartnerVariantsJson(t.getPartnerVariantsJson());
        c.setBaseCostJson(t.getBaseCostJson());
        c.setCreatedAt(t.getCreatedAt());
        c.setUpdatedAt(t.getUpdatedAt());
        return c;
    }

    /**
     * True when moving between these two choices changes what the layout may hold (the method, the
     * smallest legible text, the thread count or the print areas), so the design must be checked
     * again; false when only the look of the same limits changes.
     */
    public static boolean limitsDiffer(String printSpecJson, Object from, Object to) {
        String a = applyTo(printSpecJson, from);
        String b = applyTo(printSpecJson, to);
        Decoration da = Decoration.of(a);
        Decoration db = Decoration.of(b);
        if (!da.method().equals(db.method()) || da.minTextMm() != db.minTextMm() || da.threads() != db.threads()) return true;
        JsonNode sa = spec(a);
        JsonNode sb = spec(b);
        for (String k : List.of("trim", "printAreas", "sides", "shape")) {
            if (!Objects.equals(sa.get(k), sb.get(k))) return true;
        }
        return false;
    }

    /** The per-currency cost estimate for this choice, when the choice sets one. */
    public static Optional<Double> baseCost(String printSpecJson, Object key, String currency) {
        return find(printSpecJson, key).map(o -> o.baseCost().get(currency == null ? "" : currency.toUpperCase(Locale.ROOT)));
    }

    /** The client-facing choices: [{key, label, method}], or empty when there is no real choice. */
    public static List<Map<String, Object>> choices(String printSpecJson) {
        List<Option> all = offered(printSpecJson);
        if (all.size() < 2) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Option o : all) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", o.key());
            m.put("label", o.label());
            m.put("method", o.method());
            out.add(m);
        }
        return out;
    }

    private static JsonNode spec(String printSpecJson) {
        if (printSpecJson == null || printSpecJson.isBlank()) return JSON.createObjectNode();
        try {
            JsonNode n = JSON.readTree(printSpecJson);
            return n == null ? JSON.createObjectNode() : n;
        } catch (Exception e) {
            return JSON.createObjectNode();
        }
    }
}
