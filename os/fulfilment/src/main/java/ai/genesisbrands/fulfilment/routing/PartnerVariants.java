package ai.genesisbrands.fulfilment.routing;

import ai.genesisbrands.fulfilment.PrintTemplate;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A template's admin-only per-partner variants ({@code partnerVariantsJson}): which partner SKU
 * and options make each of the template's colours and sizes. Written by the admin's "colours from
 * partners" sync, read when quoting, routing and submitting.
 * <pre>{@code
 * { "gelato": [ { "sku": "apparel_..._gco_white", "colour": "white", "size": "m",
 *                 "options": {}, "countries": ["GB", "US"] } ] }
 * }</pre>
 * {@code colour} and {@code size} are the template's own option keys. A partner without variants
 * keeps the old behaviour: its single SKU from {@link PartnerSkus}, with the client's options as given.
 */
public final class PartnerVariants {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, List<Variant>>> TYPE = new TypeReference<>() {};

    private PartnerVariants() {}

    public record Variant(String sku, String colour, String size, Map<String, String> options, List<String> countries) {
        public Variant {
            options = options == null ? Map.of() : Map.copyOf(options);
            countries = countries == null ? List.of() : List.copyOf(countries);
        }
    }

    /** What to send one partner for one line: its SKU and the options that go with it. */
    public record Resolved(String sku, Map<String, String> options) {}

    public static Map<String, List<Variant>> read(PrintTemplate t) {
        if (t == null || t.getPartnerVariantsJson() == null || t.getPartnerVariantsJson().isBlank()) return Map.of();
        try {
            Map<String, List<Variant>> m = JSON.readValue(t.getPartnerVariantsJson(), TYPE);
            return m == null ? Map.of() : m;
        } catch (Exception e) {
            return Map.of();
        }
    }

    public static String write(Map<String, List<Variant>> variants) {
        try {
            return variants == null || variants.isEmpty() ? null : JSON.writeValueAsString(variants);
        } catch (Exception e) {
            throw new IllegalArgumentException("Could not store the variants", e);
        }
    }

    /**
     * The SKU and options for this partner and the client's choices, or empty when the partner
     * cannot make that colour/size (or does not ship that variant to the country).
     *
     * @param chosen  the client's options ({@code colour}, {@code size}, ...); may be empty
     * @param country ISO alpha-2 destination, or null when not known yet
     */
    public static Optional<Resolved> resolve(PrintTemplate t, String partnerId, Map<String, String> chosen, String country) {
        Map<String, String> picked = chosen == null ? Map.of() : chosen;
        List<Variant> list = read(t).get(partnerId);
        if (list == null || list.isEmpty()) {
            return PartnerSkus.skuFor(t, partnerId).map(sku -> new Resolved(sku, picked));
        }
        String colour = picked.get("colour");
        String size = picked.get("size");
        for (Variant v : list) {
            if (v.sku() == null || v.sku().isBlank()) continue;
            if (colour != null && !colour.equals(v.colour())) continue;
            if (size != null && v.size() != null && !size.equals(v.size())) continue;
            if (country != null && !v.countries().isEmpty() && !v.countries().contains(country)) continue;
            return Optional.of(new Resolved(v.sku(), v.options()));
        }
        return Optional.empty();
    }

    /**
     * The colour keys at least one of the given partners can make, or empty when none of them has
     * variants for this template (then every listed colour stays on offer, as before).
     */
    public static Optional<Set<String>> offeredColours(PrintTemplate t, Collection<String> partnerIds) {
        Map<String, List<Variant>> all = read(t);
        Set<String> out = new LinkedHashSet<>();
        boolean any = false;
        for (String p : partnerIds) {
            List<Variant> list = all.get(p);
            if (list == null || list.isEmpty()) continue;
            any = true;
            for (Variant v : list) if (v.colour() != null) out.add(v.colour());
        }
        return any ? Optional.of(out) : Optional.empty();
    }

    /** Replaces one partner's variants, keeping the others. */
    public static String with(PrintTemplate t, String partnerId, List<Variant> variants) {
        Map<String, List<Variant>> m = new LinkedHashMap<>(read(t));
        if (variants == null || variants.isEmpty()) m.remove(partnerId);
        else m.put(partnerId, variants);
        return write(m);
    }
}
