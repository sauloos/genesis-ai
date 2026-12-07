package ai.genesisbrands.fulfilment.render;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Content for a product with several printed sides or folded panels.
 * <p>
 * Shape: the top-level fields are the first face (the front, the outside). {@code faces} maps
 * each other face's key to the same fields, and {@code panels}, at the top level or inside a
 * face, maps a panel's key to that panel's fields:
 * <pre>{ "headline": "...", "panels": {"cover": {...}, "back": {...}},
 *   "faces": {"inside": {"panels": {"left": {...}, "middle": {...}, "right": {...}}}} }</pre>
 * Each part is read by {@link LayoutContent}, so the same caps and sanitising apply. A face the
 * agent left out gets a plain brand side ({@link #brandSide()}); a panel left out of a face that
 * has others gets the face's background with nothing on it.
 */
public final class FaceContent {

    static final int MAX_FACES = 8;
    static final int MAX_PANELS = 8;

    private FaceContent() {}

    /** The content cleaned for storage: each face and panel through {@link LayoutContent}. */
    public static Map<String, Object> clean(Map<String, Object> raw) {
        return clean(raw, true);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> clean(Map<String, Object> raw, boolean top) {
        if (raw == null) raw = Map.of();
        Map<String, Object> out = LayoutContent.from(raw).toMap();
        if (raw.get("panels") instanceof Map<?, ?> panels) {
            Map<String, Object> p = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : panels.entrySet()) {
                if (p.size() >= MAX_PANELS) break;
                if (e.getValue() instanceof Map<?, ?> m) p.put(key(e.getKey()), LayoutContent.from((Map<String, Object>) m).toMap());
            }
            if (!p.isEmpty()) out.put("panels", p);
        }
        if (top && raw.get("faces") instanceof Map<?, ?> faces) {
            Map<String, Object> f = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : faces.entrySet()) {
                if (f.size() >= MAX_FACES) break;
                if (e.getValue() instanceof Map<?, ?> m) f.put(key(e.getKey()), clean((Map<String, Object>) m, false));
            }
            if (!f.isEmpty()) out.put("faces", f);
        }
        return out;
    }

    /** The content of one face: the top level for the first face, else {@code faces[key]}, or null. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> face(Map<String, Object> content, List<PrintSpec.Face> faces, String key) {
        if (content == null) return null;
        if (!faces.isEmpty() && faces.get(0).key().equals(key)) {
            Map<String, Object> m = new LinkedHashMap<>(content);
            m.remove("faces");
            return m;
        }
        return content.get("faces") instanceof Map<?, ?> f && f.get(key) instanceof Map<?, ?> m
            ? (Map<String, Object>) m : null;
    }

    /** The panels of a face's content, or an empty map. */
    @SuppressWarnings("unchecked")
    public static Map<String, Map<String, Object>> panels(Map<String, Object> face) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        if (face != null && face.get("panels") instanceof Map<?, ?> p) {
            p.forEach((k, v) -> {
                if (v instanceof Map<?, ?> m) out.put(key(k), (Map<String, Object>) m);
            });
        }
        return out;
    }

    /** Look fields a panel takes from its side unless it sets its own. */
    static final List<String> INHERITED = List.of("background", "accent", "motif", "motifScale", "logoScale");

    /** One panel's content: its own fields over the side's look, or a blank panel in the side's look. */
    public static Map<String, Object> panel(Map<String, Object> face, String key) {
        Map<String, Object> own = panels(face).get(key);
        if (own == null) return blankPanel(face);
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : INHERITED) {
            if (face.get(k) != null) m.put(k, face.get(k));
        }
        m.putAll(own);
        return m;
    }

    /** A side the agent did not design: the logo on the brand's primary colour. */
    public static Map<String, Object> brandSide() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("variant", "centered");
        m.put("background", "primary");
        m.put("motif", "none");
        m.put("showLogo", true);
        return m;
    }

    /** A panel the agent left empty: the face's background, nothing on it. */
    public static Map<String, Object> blankPanel(Map<String, Object> face) {
        Map<String, Object> m = new LinkedHashMap<>();
        Object bg = face == null ? null : face.get("background");
        m.put("variant", LayoutComposer.BLANK);
        m.put("background", bg == null ? "paper" : bg);
        m.put("motif", "none");
        m.put("showLogo", false);
        return m;
    }

    private static String key(Object k) {
        return String.valueOf(k).trim();
    }
}
