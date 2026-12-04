package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Locale;

/**
 * How a product is decorated, from its template's print spec: {@code decoration} ({@code print},
 * the default, {@code embroidery} or {@code engraving}), {@code threads} (embroidery thread
 * colours, 1 to 12, default {@value EmbroideryLook#DEFAULT_THREADS}) and {@code engraveTone} (the
 * colour an engraving shows, {@code #rrggbb}, default {@value EngravingLook#DEFAULT_TONE}).
 * Mockups show the design as the partner delivers it, stitched ({@link EmbroideryLook}) or
 * engraved ({@link EngravingLook}), so the client sees what will arrive.
 * <p>
 * Set it to match what the print partner makes: a Printify position fixes the method (its
 * catalogue names each placeholder's {@code decoration_method}).
 */
public record Decoration(String method, int threads, String tone) {

    public static final Decoration PRINT = new Decoration("print", 0, null);

    public static Decoration embroidery(int threads) {
        return new Decoration("embroidery", threads >= 1 && threads <= 12 ? threads : EmbroideryLook.DEFAULT_THREADS, null);
    }

    public static Decoration engraving(String tone) {
        String t = tone != null && tone.trim().matches("#?[0-9a-fA-F]{6}") ? tone.trim() : EngravingLook.DEFAULT_TONE;
        return new Decoration("engraving", 0, (t.startsWith("#") ? t : "#" + t).toLowerCase(Locale.ROOT));
    }

    public boolean embroidery() {
        return "embroidery".equals(method);
    }

    /** Smallest type size (mm) the method can make legible: stitched capitals need about 6 mm. */
    public double minTextMm() {
        return embroidery() ? 8.0 : 2.2; // an 8 mm body sets capitals about 6 mm tall
    }

    /** What the method can make, for briefs; empty for print. */
    public String designNote() {
        if (embroidery()) {
            return "Embroidered, at most " + threads + " thread colours. Satin stitches drop anything under about 1 mm: "
                + "no thin outlines, rings or hairlines, no small detail. Text is set at least 6 mm tall, so use very few "
                + "words (a short line at most) and leave out anything that would not fit at that size.";
        }
        if (engraving()) {
            return "Engraved in one tone: no colour, no gradients, no fills that rely on colour contrast; bold shapes and clear text.";
        }
        return "";
    }

    public boolean engraving() {
        return "engraving".equals(method);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * The decoration a print spec names; print when it names none or cannot be read. A spec that
     * offers a choice ({@code decorations}, see {@link Decorations}) makes its first, the default;
     * {@link Decorations#effective} resolves the client's own pick.
     */
    public static Decoration of(String printSpecJson) {
        if (printSpecJson == null || printSpecJson.isBlank()) return PRINT;
        try {
            JsonNode spec = JSON.readTree(printSpecJson);
            JsonNode offered = spec.path("decorations");
            if (offered.isArray() && !offered.isEmpty() && offered.get(0).isObject()) {
                JsonNode first = offered.get(0);
                com.fasterxml.jackson.databind.node.ObjectNode chosen = JSON.createObjectNode();
                chosen.put("decoration", first.path("method").asText("print"));
                if (first.hasNonNull("threads")) chosen.set("threads", first.get("threads"));
                if (first.hasNonNull("engraveTone")) chosen.set("engraveTone", first.get("engraveTone"));
                spec = chosen;
            }
            return switch (spec.path("decoration").asText("").toLowerCase(Locale.ROOT)) {
                case "embroidery" -> embroidery(spec.path("threads").asInt(EmbroideryLook.DEFAULT_THREADS));
                case "engraving" -> engraving(spec.path("engraveTone").asText(null));
                default -> PRINT;
            };
        } catch (Exception e) {
            return PRINT;
        }
    }

    /** A short tag for cache keys: empty for print. */
    public String cacheTag() {
        if (embroidery()) return "-emb" + threads;
        if (engraving()) return "-eng" + tone.substring(1);
        return "";
    }
}
