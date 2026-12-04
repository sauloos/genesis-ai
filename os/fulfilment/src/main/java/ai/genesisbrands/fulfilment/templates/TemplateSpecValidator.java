package ai.genesisbrands.fulfilment.templates;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates the JSON shapes stored on a {@code PrintTemplate}. Returns human-readable errors with
 * the JSON path, so the admin page can show them next to the editor. Unknown extra keys are
 * allowed (the shapes are extensible); required keys and value types are not.
 *
 * <h3>printSpec</h3>
 * <pre>{@code
 * {
 *   "trim":   { "w": 85, "h": 55, "unit": "mm" },      // required; unit is mm | in | px; w,h > 0
 *   "bleed":  3,                                       // optional, >= 0, in the trim's unit
 *   "dpi":    300,                                     // optional, 72..1200
 *   "colourMode": "CMYK",                              // optional, CMYK | RGB
 *   "printAreas": [ { "key": "front", "x": 0, "y": 0, "w": 85, "h": 55 } ], // optional; unique keys
 *   "accepts": [ "brand-book" ],                       // optional; asset kinds printed from their own file
 *   "book": { "minPages": 24, "maxPages": 200, "pageStep": 2 }  // optional; see BookSpec, needs accepts
 * }
 * }</pre>
 * Required for a template that is not digital-only; for a digital-only template it may be empty.
 *
 * <h3>optionsSchema</h3>
 * <pre>{@code
 * {
 *   "sizes":  [ { "key": "A4", "label": "A4" } ],
 *   "stocks": [ { "key": "350gsm", "label": "350gsm silk" } ],
 *   "colours":[ { "key": "white", "label": "White", "hex": "#ffffff" } ],
 *   "quantityTiers": [ 50, 100, 250, 500 ]             // positive whole numbers, ascending
 * }
 * }</pre>
 * Every list is optional; each option needs a unique non-blank {@code key}.
 *
 * <h3>mockups</h3>
 * Managed by the upload endpoint: {@code [ { "key", "imageKey", "printArea", "transform" } ]}.
 */
public final class TemplateSpecValidator {

    private static final Set<String> UNITS = Set.of("mm", "in", "px");
    private static final Set<String> COLOUR_MODES = Set.of("CMYK", "RGB");
    private static final ObjectMapper JSON = new ObjectMapper();

    private TemplateSpecValidator() {}

    /** Validates a printSpec document (text). A blank value is an error only when {@code required}. */
    public static List<String> validatePrintSpec(String text, boolean required) {
        List<String> errors = new ArrayList<>();
        JsonNode root = parse(text, "printSpec", errors);
        if (root == null) {
            if (errors.isEmpty() && required) errors.add("printSpec: required for a printed template");
            return errors;
        }
        if (!root.isObject()) return List.of("printSpec: must be an object");
        JsonNode trim = root.get("trim");
        if (trim == null || !trim.isObject()) {
            errors.add("printSpec.trim: required, {w, h, unit}");
        } else {
            positive(trim, "w", "printSpec.trim.w", errors);
            positive(trim, "h", "printSpec.trim.h", errors);
            if (!trim.hasNonNull("unit") || !UNITS.contains(trim.get("unit").asText())) {
                errors.add("printSpec.trim.unit: must be one of " + UNITS);
            }
        }
        if (root.has("bleed") && !(root.get("bleed").isNumber() && root.get("bleed").asDouble() >= 0)) {
            errors.add("printSpec.bleed: must be a number >= 0");
        }
        if (root.has("dpi") && !(root.get("dpi").isInt() && root.get("dpi").asInt() >= 72 && root.get("dpi").asInt() <= 1200)) {
            errors.add("printSpec.dpi: must be a whole number from 72 to 1200");
        }
        if (root.has("colourMode") && !COLOUR_MODES.contains(root.get("colourMode").asText())) {
            errors.add("printSpec.colourMode: must be one of " + COLOUR_MODES);
        }
        JsonNode deco = root.get("decoration");
        if (deco != null && !(deco.isTextual() && List.of("print", "embroidery", "engraving").contains(deco.asText()))) {
            errors.add("printSpec.decoration: must be print, embroidery or engraving");
        }
        JsonNode shape = root.get("shape");
        if (shape != null && !shape.isNull() && !"circle".equals(shape.asText())) {
            errors.add("printSpec.shape: must be circle, or left out for a rectangle");
        }
        JsonNode tone = root.get("engraveTone");
        if (tone != null && !(tone.isTextual() && tone.asText().matches("#[0-9a-fA-F]{6}"))) {
            errors.add("printSpec.engraveTone: must be a colour like #c8a253");
        }
        JsonNode threads = root.get("threads");
        if (threads != null && !(threads.isInt() && threads.asInt() >= 1 && threads.asInt() <= 12)) {
            errors.add("printSpec.threads: must be a whole number from 1 to 12");
        }
        JsonNode accepts = root.get("accepts");
        if (accepts != null) {
            if (!accepts.isArray()) {
                errors.add("printSpec.accepts: must be a list of asset kinds");
            } else {
                for (int i = 0; i < accepts.size(); i++) {
                    if (!accepts.get(i).isTextual() || accepts.get(i).asText().isBlank()) {
                        errors.add("printSpec.accepts[" + i + "]: must be an asset kind such as brand-book");
                    }
                }
            }
        }
        JsonNode book = root.get("book");
        if (book != null) {
            if (!book.isObject()) {
                errors.add("printSpec.book: must be an object");
            } else {
                for (String n : List.of("minPages", "maxPages", "pageStep")) {
                    if (book.has(n) && !(book.get(n).isInt() && book.get(n).asInt() >= 1)) {
                        errors.add("printSpec.book." + n + ": must be a whole number >= 1");
                    }
                }
                if (book.path("minPages").asInt(1) > book.path("maxPages").asInt(Integer.MAX_VALUE)) {
                    errors.add("printSpec.book.maxPages: must be at least minPages");
                }
                for (String n : List.of("spineBaseMm", "spineMmPerPage", "coverWrapMm", "boardOverhangMm")) {
                    if (book.has(n) && !(book.get(n).isNumber() && book.get(n).asDouble() >= 0)) {
                        errors.add("printSpec.book." + n + ": must be a number >= 0");
                    }
                }
                if (accepts == null || !accepts.isArray() || accepts.isEmpty()) {
                    errors.add("printSpec.book: a book prints a finished file, so list the kinds it takes in printSpec.accepts");
                }
            }
        }
        JsonNode areas = root.get("printAreas");
        if (areas != null) {
            if (!areas.isArray()) {
                errors.add("printSpec.printAreas: must be a list");
            } else {
                Set<String> keys = new HashSet<>();
                for (int i = 0; i < areas.size(); i++) {
                    JsonNode a = areas.get(i);
                    String p = "printSpec.printAreas[" + i + "]";
                    if (!a.isObject()) { errors.add(p + ": must be an object"); continue; }
                    String key = a.path("key").asText("");
                    if (key.isBlank()) errors.add(p + ".key: required");
                    else if (!keys.add(key)) errors.add(p + ".key: duplicate '" + key + "'");
                    for (String n : List.of("x", "y")) {
                        if (!(a.path(n).isNumber() && a.path(n).asDouble() >= 0)) errors.add(p + "." + n + ": must be a number >= 0");
                    }
                    positive(a, "w", p + ".w", errors);
                    positive(a, "h", p + ".h", errors);
                }
            }
        }
        return errors;
    }

    /** Validates an optionsSchema document (text). Blank is valid. */
    public static List<String> validateOptionsSchema(String text) {
        List<String> errors = new ArrayList<>();
        JsonNode root = parse(text, "optionsSchema", errors);
        if (root == null) return errors;
        if (!root.isObject()) return List.of("optionsSchema: must be an object");
        for (String list : List.of("sizes", "stocks", "colours")) {
            JsonNode arr = root.get(list);
            if (arr == null) continue;
            if (!arr.isArray()) { errors.add("optionsSchema." + list + ": must be a list"); continue; }
            Set<String> keys = new HashSet<>();
            for (int i = 0; i < arr.size(); i++) {
                JsonNode o = arr.get(i);
                String p = "optionsSchema." + list + "[" + i + "]";
                if (!o.isObject()) { errors.add(p + ": must be an object with a key"); continue; }
                String key = o.path("key").asText("");
                if (key.isBlank()) errors.add(p + ".key: required");
                else if (!keys.add(key)) errors.add(p + ".key: duplicate '" + key + "'");
            }
        }
        JsonNode tiers = root.get("quantityTiers");
        if (tiers != null) {
            if (!tiers.isArray()) {
                errors.add("optionsSchema.quantityTiers: must be a list of whole numbers");
            } else {
                int prev = 0;
                for (int i = 0; i < tiers.size(); i++) {
                    JsonNode t = tiers.get(i);
                    if (!t.isInt() || t.asInt() < 1) { errors.add("optionsSchema.quantityTiers[" + i + "]: must be a whole number >= 1"); continue; }
                    if (t.asInt() <= prev) errors.add("optionsSchema.quantityTiers[" + i + "]: must be ascending");
                    prev = t.asInt();
                }
            }
        }
        return errors;
    }

    /** Validates a JSON object of numbers keyed by currency code, e.g. the base cost estimate. */
    public static List<String> validateCurrencyMap(String text, String name) {
        List<String> errors = new ArrayList<>();
        JsonNode root = parse(text, name, errors);
        if (root == null) return errors;
        if (!root.isObject()) return List.of(name + ": must be an object like {\"USD\": 4.5, \"GBP\": 3.6}");
        root.fields().forEachRemaining(e -> {
            if (!e.getKey().matches("[A-Z]{3}")) errors.add(name + "." + e.getKey() + ": currency must be a 3-letter code");
            if (!(e.getValue().isNumber() && e.getValue().asDouble() >= 0)) errors.add(name + "." + e.getKey() + ": must be a number >= 0");
        });
        return errors;
    }

    private static void positive(JsonNode parent, String field, String path, List<String> errors) {
        JsonNode n = parent.get(field);
        if (n == null || !n.isNumber() || n.asDouble() <= 0) errors.add(path + ": must be a number > 0");
    }

    private static JsonNode parse(String text, String name, List<String> errors) {
        if (text == null || text.isBlank()) return null;
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            errors.add(name + ": not valid JSON (" + firstLine(e.getMessage()) + ")");
            return null;
        }
    }

    private static String firstLine(String s) {
        return s == null ? "" : s.split("\n", 2)[0];
    }
}
