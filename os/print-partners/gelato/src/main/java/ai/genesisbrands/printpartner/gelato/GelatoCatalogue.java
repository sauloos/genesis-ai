package ai.genesisbrands.printpartner.gelato;

import ai.genesisbrands.platform.print.PartnerCatalogue;
import ai.genesisbrands.platform.print.PartnerVariant;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Gelato's Product API (product.gelatoapis.com, {@code /v3}) shapes: catalogs, their attribute
 * definitions and product search. Colour and size are product attributes, so every colour/size
 * pair is its own productUid. Written from the public OpenAPI description; marked VERIFY where
 * the exact names were not confirmed against a live reply.
 */
final class GelatoCatalogue {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GelatoCatalogue() {}

    /** One catalog's attributes: attribute uid to (value uid to value title), plus attribute titles. */
    record Attributes(Map<String, Map<String, String>> values, Map<String, String> titles) {
        String title(String attr, String value) {
            return values.getOrDefault(attr, Map.of()).getOrDefault(value, pretty(value));
        }
    }

    /** {@code GET /v3/catalogs}: a bare list or one wrapped in data/catalogs. */
    static List<PartnerCatalogue> parseCatalogs(JsonNode root) {
        List<PartnerCatalogue> out = new ArrayList<>();
        for (JsonNode c : list(root, "data", "catalogs")) {
            String id = c.path("catalogUid").asText("");
            if (!id.isBlank()) out.add(new PartnerCatalogue(id, c.path("title").asText(id)));
        }
        return out;
    }

    /** {@code GET /v3/catalogs/{uid}}: productAttributes[] with values[]. */
    static Attributes parseCatalog(JsonNode root) {
        Map<String, Map<String, String>> values = new LinkedHashMap<>();
        Map<String, String> titles = new LinkedHashMap<>();
        for (JsonNode a : root.path("productAttributes")) {
            String uid = a.path("productAttributeUid").asText("");
            if (uid.isBlank()) continue;
            titles.put(uid, a.path("title").asText(uid));
            Map<String, String> v = new LinkedHashMap<>();
            for (JsonNode val : a.path("values")) {
                String vid = val.path("productAttributeValueUid").asText("");
                if (!vid.isBlank()) v.put(vid, val.path("title").asText(pretty(vid)));
            }
            values.put(uid, v);
        }
        return new Attributes(values, titles);
    }

    /** The product's attributes ({@code GET /v3/products/{uid}}), attribute uid to value uid. */
    static Map<String, String> attributes(JsonNode product) {
        Map<String, String> out = new LinkedHashMap<>();
        product.path("attributes").properties().forEach(e -> out.put(e.getKey(), e.getValue().asText()));
        return out;
    }

    /** The attribute that carries the garment/product colour, never a print colour mode like ColorType. // VERIFY */
    static String colourAttribute(Set<String> attrs) {
        return pick(attrs, "garmentcolor", "garmentcolour", "color", "colour");
    }

    /** The attribute that carries the size, e.g. GarmentSize. // VERIFY */
    static String sizeAttribute(Set<String> attrs) {
        // Paper products (books, cards) are sized by their format, so a portrait book lists its landscape twin.
        return pick(attrs, "garmentsize", "size", "paperformat");
    }

    private static String pick(Set<String> attrs, String... wanted) {
        for (String w : wanted) {
            for (String a : attrs) {
                String l = a.toLowerCase(Locale.ROOT);
                if (l.contains(w) && !l.contains("type") && !l.contains("mode")) return a;
            }
        }
        return null;
    }

    /** {@code POST /v3/catalogs/{uid}/products:search}: every product sharing the base's other attributes. */
    static String searchBody(Map<String, String> base, Attributes cat, String colourAttr, String sizeAttr, int limit, int offset) {
        ObjectNode n = JSON.createObjectNode();
        ObjectNode f = n.putObject("attributeFilters");
        base.forEach((k, v) -> {
            // Only attributes the catalog defines can filter it (a chosen catalogue may know fewer than the product).
            if (!k.equals(colourAttr) && !k.equals(sizeAttr) && cat.values().containsKey(k)) f.putArray(k).add(v);
        });
        n.put("limit", limit);
        n.put("offset", offset);
        return n.toString();
    }

    static List<JsonNode> products(JsonNode root) {
        return list(root, "products", "data");
    }

    static PartnerVariant variant(JsonNode product, Attributes cat, String colourAttr, String sizeAttr) {
        Map<String, String> a = attributes(product);
        String colour = colourAttr == null ? null : a.get(colourAttr);
        String size = sizeAttr == null ? null : a.get(sizeAttr);
        List<String> countries = new ArrayList<>();
        product.path("supportedCountries").forEach(c -> countries.add(c.asText()));
        return new PartnerVariant(product.path("productUid").asText(),
            colour, colour == null ? null : cat.title(colourAttr, colour),
            size, size == null ? null : cat.title(sizeAttr, size), Map.of(), countries);
    }

    /** True when the catalog defines every attribute of the product, and each value the product has. */
    static boolean holds(Attributes cat, Map<String, String> productAttrs) {
        if (cat.values().isEmpty() || !cat.values().keySet().containsAll(productAttrs.keySet())) return false;
        return productAttrs.entrySet().stream().allMatch(e -> {
            Map<String, String> vals = cat.values().get(e.getKey());
            return vals.isEmpty() || vals.containsKey(e.getValue());
        });
    }

    /**
     * Catalogues ordered so the ones whose uid shares a word with the product uid come first
     * ({@code bag_product_bsc_tote-bag_...} tries {@code tote-bags} early), so the search usually
     * reads one or two catalogues, not all of them.
     */
    static List<PartnerCatalogue> likelyFirst(List<PartnerCatalogue> all, String productUid) {
        Set<String> words = new java.util.HashSet<>();
        for (String w : (productUid == null ? "" : productUid.toLowerCase(Locale.ROOT)).split("[^a-z0-9]+")) {
            if (w.length() > 2) words.add(stem(w));
        }
        List<PartnerCatalogue> out = new ArrayList<>(all);
        out.sort(java.util.Comparator.comparingLong((PartnerCatalogue c) -> -java.util.Arrays.stream(c.id().toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
            .filter(w -> w.length() > 2 && words.contains(stem(w))).count()));
        return out; // stable: ties keep Gelato's order
    }

    private static String stem(String w) {
        return w.endsWith("s") && w.length() > 3 ? w.substring(0, w.length() - 1) : w;
    }

    private static List<JsonNode> list(JsonNode root, String... wrappers) {
        JsonNode arr = root;
        if (!arr.isArray()) {
            for (String w : wrappers) {
                if (root.path(w).isArray()) { arr = root.path(w); break; }
            }
        }
        List<JsonNode> out = new ArrayList<>();
        if (arr.isArray()) arr.forEach(out::add);
        return out;
    }

    /** A value uid as a readable name when the catalog gives no title: {@code heather-grey} to "Heather grey". */
    static String pretty(String uid) {
        if (uid == null || uid.isBlank()) return uid;
        String s = uid.replace('_', ' ').replace('-', ' ').trim();
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

}
