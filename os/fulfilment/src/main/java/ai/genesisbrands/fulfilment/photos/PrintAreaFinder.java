package ai.genesisbrands.fulfilment.photos;

import ai.genesisbrands.fulfilment.render.MockupCompositor;
import com.fasterxml.jackson.databind.JsonNode;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Asks a vision model where a design goes on a product photo, and turns its answer into a print
 * area the compositor reads ({@code {x, y, w, h, corners?, bends?}} in the photo's pixels).
 *
 * <p>The photo is sent at most {@link #MAX_SIDE} pixels on its long side and the answer is scaled
 * back. The model picks the shape: a box for a flat surface facing the camera, perspective for a
 * flat surface at an angle, curved for one that bends (a cap's front, a mug, a worn shirt).
 */
final class PrintAreaFinder {

    static final int MAX_SIDE = 1536;
    static final int MAX_SHORT_SIDE = 768;

    /**
     * Products whose decoration is centred on a seam rather than kept off it. On a cap the front of the
     * crown is two panels sewn together down the middle, and the logo straddles that seam; told only to
     * avoid seams, the model put the area on one panel of every angled cap photo.
     */
    static final Map<String, String> CENTRE_SEAM = Map.of(
        "CAP", "On a cap the front of the crown is usually two panels joined by a vertical centre seam that runs "
            + "down from the top button to the middle of the brim. Centre the area on that seam, so the seam runs "
            + "through the middle of the area and the same amount of it sits on each front panel. When the cap is "
            + "seen at an angle, the front panel turning away from the camera looks narrower, so the half of the "
            + "area on that panel is narrower too: use shape \"curved\" and follow the crown. Never put the whole "
            + "area on one panel.\n");

    private PrintAreaFinder() {}

    /**
     * Products whose surface is found from landmarks rather than drawn corners. Asked for corners and
     * bends, the model drew a level, symmetric box on every cap however the cap was tilted or turned.
     * It points at a cap's physical features well, and the curved surface follows from them in code.
     */
    static boolean byLandmarks(String assetKind) {
        return "CAP".equals(assetKind);
    }

    static String capPrompt(String label, int width, int height) {
        PhotoPrompts.Product p = PhotoPrompts.product("CAP", label);
        return "This is a product photo of " + p.subject() + ". It is " + width + "x" + height
            + " pixels; x grows to the right and y downwards from the top-left corner.\n"
            + "Point at four features of the cap's front, exactly where they are in this photo (the cap may be tilted, "
            + "turned or seen from above; do not straighten anything):\n"
            + "- seamMid: a point on the front centre seam halfway up between the brim and the button on top (on a "
            + "cap with no centre seam, the middle of the front at that height).\n"
            + "- brimMid: where the crown meets the top of the brim, directly below the front centre seam (the seam "
            + "running down the middle of the front; on a cap with no centre seam, the middle of the front).\n"
            + "- brimLeft and brimRight: where the crown meets the top of the brim, directly below the seams that end "
            + "the two front panels on the left and right of the photo (where the front meets the side panels or the "
            + "mesh). When a side is turned away, its point is close to brimMid; that is expected.\n"
            + "When several caps are visible, use the largest, most front-facing one.\n"
            + "found: false if the cap's front cannot be seen.";
    }

    static Map<String, Object> capSchema() {
        Map<String, Object> point = Map.of("type", "array", "items", Map.of("type", "number"));
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("found", Map.of("type", "boolean"));
        for (String k : List.of("seamMid", "brimLeft", "brimMid", "brimRight")) props.put(k, point);
        return Map.of("type", "object", "additionalProperties", false,
            "required", List.of("found", "seamMid", "brimLeft", "brimMid", "brimRight"), "properties", props);
    }

    /** A cap's front panels together, measured round the crown along the brim, in mm. */
    static final double CAP_FRONT_MM = 194;
    /** The crown seen from above is about a circle of this radius (a 58 cm head), in mm. */
    static final double CAP_RADIUS_MM = 92;
    /** The front centre seam from the brim to the button, in mm. */
    static final double CAP_SEAM_MM = 110;
    /** How far above the brim an embroidered front logo starts: half an inch. */
    static final double CAP_LIFT_MM = 12.7;
    /** The usual embroidered front logo when the template gives no size: 4.5 x 2.25 in. */
    static final double CAP_LOGO_W_MM = 114, CAP_LOGO_H_MM = 57;

    /**
     * The print area on a cap from its landmarks (in the sent photo's pixels, scaled back by
     * {@code scale}). The crown-brim line through brimLeft, brimMid and brimRight gives the tilt and
     * the bow; the centre seam sitting off the middle of that line is the turn, so the half turning
     * away comes out narrower; the seam halfway up gives the crown's height and which way is up. The area is
     * the partner's real size, centred on the seam, a little above the brim, narrowing with the dome.
     */
    static Map<String, Object> capArea(JsonNode answer, double scale, int width, int height, RealArea real) {
        if (answer == null || !answer.path("found").asBoolean(false)) {
            throw new IllegalArgumentException("The vision model could not find the cap's front in this photo.");
        }
        double[] b = pt(answer.path("seamMid"), scale), l = pt(answer.path("brimLeft"), scale),
            m = pt(answer.path("brimMid"), scale), r = pt(answer.path("brimRight"), scale);
        if (b == null || l == null || m == null || r == null) {
            throw new IllegalArgumentException("The vision model did not point at the cap's seam and brim.");
        }
        // Up the seam to the button: twice the way to the seam's midpoint.
        double ux = 2 * (b[0] - m[0]), uy = 2 * (b[1] - m[1]);
        double crown = Math.hypot(ux, uy);
        double half = Math.max(Math.hypot(m[0] - l[0], m[1] - l[1]), Math.hypot(r[0] - m[0], r[1] - m[1]));
        if (crown < 20 || half < 20 || l[0] >= r[0]) {
            throw new IllegalArgumentException("The cap's seam and brim points the vision model found do not form a front.");
        }
        double wMm = real != null ? real.w() : CAP_LOGO_W_MM, hMm = real != null ? real.h() : CAP_LOGO_H_MM;
        if (real != null && "in".equalsIgnoreCase(real.unit())) { wMm *= 25.4; hMm *= 25.4; }
        else if (real != null && "cm".equalsIgnoreCase(real.unit())) { wMm *= 10; hMm *= 10; }
        // Across: the brim points are the ends of a curved front, so the photo shows its chord, and
        // the middle (where the logo is) takes more of that chord than its share of the curve.
        double f = Math.max(0.3, Math.min(0.85, chord(wMm / 2) / chord(CAP_FRONT_MM / 2)));
        // Up: a share of the seam from brim to button, the same on every photo of the cap however
        // wide it looks, so a logo sits at the same height on the crown in each.
        double hs = Math.min(0.6, hMm / CAP_SEAM_MM);
        double s0 = CAP_LIFT_MM / CAP_SEAM_MM, s1 = Math.min(0.85, s0 + hs);
        double[][] c = {edge(l, m, r, ux, uy, s1, -f), edge(l, m, r, ux, uy, s1, f),
            edge(l, m, r, ux, uy, s0, f), edge(l, m, r, ux, uy, s0, -f)};
        double sm = (s0 + s1) / 2;
        double[][] bends = {edge(l, m, r, ux, uy, s1, 0), edge(l, m, r, ux, uy, sm, f),
            edge(l, m, r, ux, uy, s0, 0), edge(l, m, r, ux, uy, sm, -f)};
        List<List<Long>> corners = new ArrayList<>(), bendPts = new ArrayList<>();
        for (double[] p : c) corners.add(List.of(clampL(p[0], width), clampL(p[1], height)));
        for (double[] p : bends) bendPts.add(List.of(clampL(p[0], width), clampL(p[1], height)));
        double[] bb = MockupCompositor.Area.bounds(flat(corners), flat(bendPts));
        if (bb[2] < 16 || bb[3] < 16) throw new IllegalArgumentException("The print area the vision model found is too small.");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", Math.round(Math.max(0, bb[0])));
        out.put("y", Math.round(Math.max(0, bb[1])));
        out.put("w", Math.round(Math.min(width - Math.max(0, bb[0]), bb[2])));
        out.put("h", Math.round(Math.min(height - Math.max(0, bb[1]), bb[3])));
        out.put("corners", corners);
        out.put("bends", bendPts);
        try {
            MockupCompositor.Area.from(out);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The cap points the vision model found do not form a surface.");
        }
        return out;
    }

    /** Half the chord of a stretch of the crown {@code 2 * halfArcMm} long, centred on the seam. */
    static double chord(double halfArcMm) {
        return CAP_RADIUS_MM * Math.sin(Math.min(Math.PI / 2, halfArcMm / CAP_RADIUS_MM));
    }

    /**
     * A point on the crown at height {@code s} (0 at the brim, 1 at the button) and {@code t} across
     * (-1 at the left front seam, 0 the centre seam, 1 the right): the crown-brim curve moved up the
     * seam and drawn in as the dome narrows.
     */
    static double[] edge(double[] l, double[] m, double[] r, double ux, double uy, double s, double t) {
        double k = 1 - 0.45 * s * s;
        double qx = t * (r[0] - l[0]) / 2 + t * t * ((l[0] + r[0]) / 2 - m[0]);
        double qy = t * (r[1] - l[1]) / 2 + t * t * ((l[1] + r[1]) / 2 - m[1]);
        return new double[]{m[0] + s * ux + k * qx, m[1] + s * uy + k * qy};
    }

    private static double[] pt(JsonNode p, double scale) {
        if (!p.isArray() || p.size() != 2 || !p.get(0).isNumber() || !p.get(1).isNumber()) return null;
        return new double[]{p.get(0).asDouble() * scale, p.get(1).asDouble() * scale};
    }

    private static long clampL(double v, int max) {
        return Math.round(Math.max(0, Math.min(max, v)));
    }

    /**
     * The area the print partner really decorates on the photo's product, from its template's print
     * spec: width and height in the spec's unit, and whether it is embroidered.
     */
    record RealArea(double w, double h, String unit, boolean embroidery) {

        /** The first print area of a print spec (else its trim); null when the spec has neither. */
        static RealArea of(JsonNode spec) {
            if (spec == null || !spec.isObject()) return null;
            JsonNode a = spec.path("printAreas").path(0);
            if (!a.isObject()) a = spec.path("trim");
            double w = a.path("w").asDouble(0), h = a.path("h").asDouble(0);
            if (w <= 0 || h <= 0) return null;
            return new RealArea(w, h, spec.path("trim").path("unit").asText("mm"),
                "embroidery".equalsIgnoreCase(spec.path("decoration").asText("")));
        }

        String describe() {
            String n = fmt(w) + " x " + fmt(h) + " " + unit;
            return "The print partner " + (embroidery ? "embroiders" : "prints") + " an area of exactly " + n
                + " (width x height) on this product. Mark that area at its real size: judge the scale from the "
                + "product's real dimensions, so the marked area covers as much of the product as " + n
                + " really would, and keep its width-to-height ratio at about " + fmt(w) + ":" + fmt(h)
                + " (measured along the surface, before perspective or curvature). Centre it where the partner "
                + "places it on " + "this product.\n";
        }

        private static String fmt(double d) {
            return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
        }
    }

    static String prompt(String assetKind, String label, int width, int height) {
        return prompt(assetKind, label, width, height, null);
    }

    static String prompt(String assetKind, String label, int width, int height, RealArea real) {
        PhotoPrompts.Product p = PhotoPrompts.product(assetKind, label);
        return "This is a product photo of " + p.subject() + ". It is " + width + "x" + height
            + " pixels; x grows to the right and y downwards from the top-left corner.\n"
            + "Mark the print area: where a printer would put a customer's logo or design on " + p.surface()
            + ". Use the usual printable area for this product, not the whole item: keep clear of "
            + (CENTRE_SEAM.containsKey(assetKind) ? "" : "seams, ") + "edges, "
            + "folds, straps, handles, brims and anything covering the surface (hands, other objects). "
            + CENTRE_SEAM.getOrDefault(assetKind, "")
            + (real == null ? "" : "\n" + real.describe())
            + "When several of these products are visible, use the largest, most front-facing one.\n"
            + "Give the four corners in order top-left, top-right, bottom-right, bottom-left, as they appear in the photo.\n"
            + "shape: \"box\" when the surface is flat and faces the camera squarely; \"perspective\" when it is flat "
            + "but seen at an angle; \"curved\" when the surface bends (a cap's front panel, a mug or bottle, a worn "
            + "garment). bends: the point halfway along the top, right, bottom and left edges that each edge passes "
            + "through; for a straight edge it is simply the edge's midpoint.\n"
            + "found: false if the product or its printable surface cannot be seen.";
    }

    static Map<String, Object> schema() {
        Map<String, Object> point = Map.of("type", "array", "items", Map.of("type", "number"));
        Map<String, Object> four = Map.of("type", "array", "items", point);
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("found", Map.of("type", "boolean"));
        props.put("shape", Map.of("type", "string", "enum", List.of("box", "perspective", "curved")));
        props.put("corners", four);
        props.put("bends", four);
        return Map.of("type", "object", "additionalProperties", false,
            "required", List.of("found", "shape", "corners", "bends"), "properties", props);
    }

    /** The photo as sent: no larger than {@link #MAX_SIDE}, with the factor that maps back to the original. */
    record Sent(BufferedImage image, double scale) {}

    static Sent shrink(BufferedImage src) {
        int longSide = Math.max(src.getWidth(), src.getHeight());
        int shortSide = Math.min(src.getWidth(), src.getHeight());
        // The vision model scales any larger photo down to a short side of MAX_SHORT_SIDE before it looks,
        // and then answers in its own pixels rather than the size the prompt states. Sending it at that
        // size already keeps both the same.
        double f = Math.min(1.0, Math.min((double) MAX_SIDE / longSide, (double) MAX_SHORT_SIDE / shortSide));
        if (f >= 1.0) return new Sent(src, 1);
        int w = Math.max(1, (int) Math.round(src.getWidth() * f));
        int h = Math.max(1, (int) Math.round(src.getHeight() * f));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return new Sent(out, (double) src.getWidth() / w);
    }

    /**
     * The model's answer as a print area in the original photo's pixels, clamped inside it.
     *
     * @throws IllegalArgumentException when nothing usable was found
     */
    static Map<String, Object> toArea(JsonNode answer, double scale, int width, int height) {
        if (answer == null || !answer.path("found").asBoolean(false)) {
            throw new IllegalArgumentException("The vision model could not find the printable surface in this photo.");
        }
        List<List<Long>> corners = points(answer.path("corners"), scale, width, height);
        if (corners == null) throw new IllegalArgumentException("The vision model did not return four corners.");
        String shape = answer.path("shape").asText("box");
        List<List<Long>> bends = "curved".equals(shape) ? points(answer.path("bends"), scale, width, height) : null;

        double[] c = flat(corners);
        double[] b = bends == null ? null : flat(bends);
        double[] bb = MockupCompositor.Area.bounds(c, b);
        // A curve can bow past the photo's edge even with its points inside; drop the bends then.
        if (b != null && (bb[0] < 0 || bb[1] < 0 || bb[0] + bb[2] > width || bb[1] + bb[3] > height)) {
            bends = null;
            b = null;
            bb = MockupCompositor.Area.bounds(c, null);
        }
        if (bb[2] < 16 || bb[3] < 16) throw new IllegalArgumentException("The print area the vision model found is too small.");

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", Math.round(bb[0]));
        m.put("y", Math.round(bb[1]));
        m.put("w", Math.round(bb[2]));
        m.put("h", Math.round(bb[3]));
        if ("box".equals(shape)) return m;
        m.put("corners", corners);
        if (bends != null) m.put("bends", bends);
        try {
            MockupCompositor.Area.from(m);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("The corners the vision model found do not form a surface.");
        }
        return m;
    }

    private static List<List<Long>> points(JsonNode arr, double scale, int width, int height) {
        if (!arr.isArray() || arr.size() != 4) return null;
        List<List<Long>> out = new ArrayList<>();
        for (JsonNode pt : arr) {
            if (!pt.isArray() || pt.size() != 2 || !pt.get(0).isNumber() || !pt.get(1).isNumber()) return null;
            long x = Math.round(Math.max(0, Math.min(width, pt.get(0).asDouble() * scale)));
            long y = Math.round(Math.max(0, Math.min(height, pt.get(1).asDouble() * scale)));
            out.add(List.of(x, y));
        }
        return out;
    }

    private static double[] flat(List<List<Long>> pts) {
        double[] d = new double[8];
        for (int i = 0; i < 4; i++) {
            d[i * 2] = pts.get(i).get(0);
            d[i * 2 + 1] = pts.get(i).get(1);
        }
        return d;
    }
}
