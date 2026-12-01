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

    public boolean engraving() {
        return "engraving".equals(method);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The decoration a print spec names; print when it names none or cannot be read. */
    public static Decoration of(String printSpecJson) {
        if (printSpecJson == null || printSpecJson.isBlank()) return PRINT;
        try {
            JsonNode spec = JSON.readTree(printSpecJson);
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
