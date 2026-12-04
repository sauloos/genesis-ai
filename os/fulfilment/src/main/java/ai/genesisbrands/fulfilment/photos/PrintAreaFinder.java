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
