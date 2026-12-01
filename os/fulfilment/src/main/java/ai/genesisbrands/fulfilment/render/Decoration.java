package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Locale;

/**
 * How a product is decorated, from its template's print spec: {@code decoration} ({@code print},
 * the default, or {@code embroidery}) and {@code threads} (embroidery thread colours, 1 to 12,
 * default {@value EmbroideryLook#DEFAULT_THREADS}). Mockups of an embroidered product show the design
 * as stitching ({@link EmbroideryLook}), so the client sees what will be delivered.
 * <p>
 * Set it to match what the print partner makes: a Printify position fixes the method (its
 * catalogue names each placeholder's {@code decoration_method}).
 */
public record Decoration(boolean embroidery, int threads) {

    public static final Decoration PRINT = new Decoration(false, 0);

    public static Decoration embroidery(int threads) {
        return new Decoration(true, threads >= 1 && threads <= 12 ? threads : EmbroideryLook.DEFAULT_THREADS);
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The decoration a print spec names; print when it names none or cannot be read. */
    public static Decoration of(String printSpecJson) {
        if (printSpecJson == null || printSpecJson.isBlank()) return PRINT;
        try {
            JsonNode spec = JSON.readTree(printSpecJson);
            if (!"embroidery".equals(spec.path("decoration").asText("").toLowerCase(Locale.ROOT))) return PRINT;
            return embroidery(spec.path("threads").asInt(EmbroideryLook.DEFAULT_THREADS));
        } catch (Exception e) {
            return PRINT;
        }
    }

    /** A short tag for cache keys: empty for print. */
    public String cacheTag() {
        return embroidery ? "-emb" + threads : "";
    }
}
