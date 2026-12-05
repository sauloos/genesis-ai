package ai.genesisbrands.fulfilment.templates;

import ai.genesisbrands.fulfilment.PrintTemplate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Which asset kinds a print template takes, from its spec's {@code accepts} list
 * ({@code printSpec.accepts: ["brand-book"]}).
 * <p>
 * A template that lists kinds prints only those, from the asset's own finished file (a hardcover
 * book takes only a finished book). A template that lists none is laid out by the platform from
 * whatever the client picks, as before. A kind that some template lists is shown only those
 * templates; a kind no template lists is shown every template that lists none.
 * <p>
 * The kinds are opaque strings the asset's module names; the platform only compares them.
 */
public final class AcceptedKinds {

    private static final ObjectMapper JSON = new ObjectMapper();

    private AcceptedKinds() {}

    /** The kinds a template accepts, lower-case; empty when it lists none or has no readable spec. */
    public static List<String> of(PrintTemplate t) {
        return t == null ? List.of() : of(t.getPrintSpecJson());
    }

    /** The kinds a printSpec document accepts, lower-case; empty when it lists none. */
    public static List<String> of(String printSpecJson) {
        if (printSpecJson == null || printSpecJson.isBlank()) return List.of();
        try {
            JsonNode a = JSON.readTree(printSpecJson).get("accepts");
            if (a == null || !a.isArray()) return List.of();
            List<String> out = new ArrayList<>();
            for (JsonNode k : a) {
                String s = norm(k.asText(null));
                if (s != null && !out.contains(s)) out.add(s);
            }
            return List.copyOf(out);
        } catch (Exception e) {
            return List.of();
        }
    }

    /** True when the template prints the asset's own file (it lists accepted kinds). */
    public static boolean printsAsIs(PrintTemplate t) {
        return !of(t).isEmpty();
    }

    /**
     * What a product printed as it is from this template is called, from the spec's
     * {@code productName} ({@code "Premium {made}"}): {@code {made}} becomes what it is made from
     * ("Premium brand book" on a "Premium hardcover photo book"). Null when the spec names none.
     */
    public static String productName(PrintTemplate t) {
        if (t == null || t.getPrintSpecJson() == null || t.getPrintSpecJson().isBlank()) return null;
        try {
            String n = JSON.readTree(t.getPrintSpecJson()).path("productName").asText("").trim();
            if (n.isEmpty()) return null;
            List<String> kinds = of(t);
            String made = kinds.isEmpty() ? "" : kinds.get(0).replace('-', ' ');
            n = n.replace("{made}", made).replaceAll("\\s+", " ").trim();
            return n.isEmpty() ? null : Character.toUpperCase(n.charAt(0)) + n.substring(1);
        } catch (Exception e) {
            return null;
        }
    }

    /** True when the template's trim is wider than tall, false when taller, null when it has no readable trim. */
    public static Boolean landscapeTrim(PrintTemplate t) {
        if (t == null || t.getPrintSpecJson() == null || t.getPrintSpecJson().isBlank()) return null;
        try {
            JsonNode trim = JSON.readTree(t.getPrintSpecJson()).path("trim");
            double w = trim.path("w").asDouble(0), h = trim.path("h").asDouble(0);
            return w > 0 && h > 0 && w != h ? w > h : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Drops the templates that print a file as it is (a book) with pages running the other way to
     * that file; every other template stays. {@code landscape} null keeps them all.
     */
    public static List<PrintTemplate> fitShape(List<PrintTemplate> templates, Boolean landscape) {
        if (landscape == null) return templates;
        return templates.stream().filter(t -> {
            if (!printsAsIs(t)) return true;
            Boolean l = landscapeTrim(t);
            return l == null || l.equals(landscape);
        }).toList();
    }

    /**
     * Whether an asset of {@code kind} may go on {@code t}, given every active template.
     *
     * @param kind the asset's kind (or a deliverable's print kind); null for "any design"
     */
    public static boolean allows(PrintTemplate t, String kind, Collection<PrintTemplate> active) {
        List<String> accepts = of(t);
        String k = norm(kind);
        if (!accepts.isEmpty()) return k != null && accepts.contains(k);
        return k == null || !listedByAny(k, active);
    }

    /** The templates an asset of {@code kind} may go on, in the given order. */
    public static List<PrintTemplate> filter(String kind, List<PrintTemplate> active) {
        return active.stream().filter(t -> allows(t, kind, active)).toList();
    }

    private static boolean listedByAny(String kind, Collection<PrintTemplate> active) {
        if (active == null) return false;
        for (PrintTemplate t : active) {
            if (of(t).contains(kind)) return true;
        }
        return false;
    }

    private static String norm(String s) {
        return s == null || s.isBlank() ? null : s.trim().toLowerCase(Locale.ROOT);
    }
}
