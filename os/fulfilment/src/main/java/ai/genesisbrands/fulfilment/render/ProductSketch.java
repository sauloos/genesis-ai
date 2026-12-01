package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Locale;
import java.util.Map;

/**
 * A brandless product mockup for a template that has no uploaded product photo: a simple drawing
 * of the product as print partners sell it (a business card pair, a tee, a mug, a roll-up banner),
 * proportioned from the template's trim size, in its first offered colour or stock, with a neutral
 * "your design goes here" mark where the print goes. It carries no client data and no text.
 * <p>
 * The SVG is built only from numbers and the fixed colours below; template text (names, option
 * labels) is matched against known words and never written into the markup.
 */
public final class ProductSketch {

    private ProductSketch() {}

    static final double W = 400;
    static final double H = 280;

    private static final String PAPER = "#FFFFFF";
    private static final String PAPER_BACK = "#EEF0F2";
    private static final String LINE = "#C3C8CF";
    private static final String STEEL = "#5F6670";

    private static final Map<String, String> COLOURS = Map.ofEntries(
        Map.entry("white", "#F7F7F5"), Map.entry("black", "#2A2C30"), Map.entry("navy", "#22304D"),
        Map.entry("heather", "#B7B9BD"), Map.entry("grey", "#B7B9BD"), Map.entry("gray", "#B7B9BD"),
        Map.entry("stone", "#CEC5B3"), Map.entry("natural", "#ECE4D2"), Map.entry("silver", "#C9CDD2"),
        Map.entry("kraft", "#C8A27A"), Map.entry("oak", "#B98D5E"));

    /** The facts a sketch needs from a template. */
    record Spec(String kind, double ratio, boolean twoSided, String colour, String stock, String frame) {}

    /** The SVG for a template, from its asset kind, print spec and options (any may be null). */
    public static String svg(String assetKind, String printSpecJson, String optionsJson, ObjectMapper json) {
        return draw(spec(assetKind, printSpecJson, optionsJson, json));
    }

    static Spec spec(String assetKind, String printSpecJson, String optionsJson, ObjectMapper json) {
        double ratio = 0.7;
        boolean twoSided = false;
        String colour = null;
        String stock = null;
        String frame = null;
        try {
            if (printSpecJson != null && !printSpecJson.isBlank()) {
                JsonNode p = json.readTree(printSpecJson);
                double w = p.path("trim").path("w").asDouble(0);
                double h = p.path("trim").path("h").asDouble(0);
                if (w > 0 && h > 0) ratio = w / h;
                twoSided = p.path("areas").size() > 1;
            }
            if (optionsJson != null && !optionsJson.isBlank()) {
                JsonNode o = json.readTree(optionsJson);
                JsonNode c = o.path("colours").path(0);
                String label = c.path("label").asText(c.path("key").asText(""));
                if (label.toLowerCase(Locale.ROOT).contains("frame")) frame = named(label);
                else colour = named(label);
                for (JsonNode s : o.path("stocks")) {
                    String named = named(s.path("label").asText(""));
                    if (named != null) { stock = named; break; }
                }
            }
        } catch (Exception e) {
            // unreadable spec or options: draw with the defaults
        }
        return new Spec(assetKind == null ? "" : assetKind.toUpperCase(Locale.ROOT), ratio, twoSided, colour, stock, frame);
    }

    /** The fixed colour for a known colour word in a label, or null. */
    static String named(String label) {
        if (label == null) return null;
        String l = label.toLowerCase(Locale.ROOT);
        for (String word : new String[]{"heather", "white", "black", "navy", "stone", "natural", "silver", "kraft", "oak", "grey", "gray"}) {
            if (l.contains(word)) return COLOURS.get(word);
        }
        return null;
    }

    static String draw(Spec s) {
        Svg g = new Svg();
        g.shadow(W / 2, 252, 120, 9);
        switch (s.kind()) {
            case "TSHIRT" -> tee(g, or(s.colour(), COLOURS.get("white")));
            case "HOODIE" -> hoodie(g, or(s.colour(), COLOURS.get("white")));
            case "CAP" -> cap(g, or(s.colour(), COLOURS.get("black")));
            case "TOTE" -> tote(g, or(s.colour(), COLOURS.get("natural")));
            case "APRON" -> apron(g, or(s.colour(), COLOURS.get("black")));
            case "MUG" -> mug(g, or(s.colour(), COLOURS.get("white")));
            case "BOTTLE" -> bottle(g, or(s.colour(), COLOURS.get("silver")));
            case "TUMBLER" -> tumbler(g, or(s.colour(), COLOURS.get("silver")));
            case "CUP_SLEEVE" -> cupSleeve(g, or(s.stock(), COLOURS.get("kraft")));
            case "SHOPPING_BAG" -> shoppingBag(g, or(s.stock(), COLOURS.get("kraft")));
            case "MAILER_BOX" -> mailerBox(g, or(s.stock(), COLOURS.get("kraft")));
            case "TISSUE" -> tissue(g);
            case "LABEL" -> jarLabel(g, s.ratio());
            case "STICKER" -> sticker(g);
            case "PEN" -> pen(g, or(s.colour(), COLOURS.get("black")));
            case "KEYCHAIN" -> keychain(g, s.ratio());
            case "BROCHURE" -> brochure(g);
            case "STANDUP_BANNER" -> rollUp(g, s.ratio());
            case "WINDOW_DECAL" -> windowDecal(g, s.ratio());
            case "A_FRAME" -> aFrame(g, s.ratio());
            case "VINYL_BANNER" -> vinylBanner(g, s.ratio());
            case "DESK_SIGN" -> deskSign(g, s.ratio());
            case "TABLECLOTH" -> tablecloth(g);
            case "LANYARD" -> lanyard(g);
            case "NAME_BADGE" -> nameBadge(g, s.ratio());
            case "BRAND_BOOK_PRINTED" -> book(g);
            case "ART_PRINT" -> framed(g, s.ratio(), or(s.frame(), COLOURS.get("black")));
            case "CANVAS" -> canvas(g, s.ratio());
            case "ENVELOPE" -> envelope(g, s.ratio());
            case "NOTEPAD" -> notepad(g, s.ratio());
            case "LETTERHEAD", "COMPLIMENT_SLIP" -> sheet(g, s.ratio(), false, true);
            default -> sheet(g, s.ratio(), s.twoSided(), false);
        }
        return g.done();
    }

    private static String or(String v, String fallback) {
        return v == null ? fallback : v;
    }

    // ── flat print ──

    /** A sheet or card at its real proportions; a second, offset one behind when printed both sides. */
    private static void sheet(Svg g, double ratio, boolean twoSided, boolean document) {
        double[] r = fit(ratio, twoSided ? 220 : 240, twoSided ? 190 : 210);
        double x = (W - r[0]) / 2;
        double y = (H - r[1]) / 2 - 8;
        double rx = Math.min(r[0], r[1]) < 140 ? 4 : 2;
        if (twoSided) {
            g.rect(x + 22, y - 14, r[0], r[1], rx, PAPER_BACK, LINE);
            x -= 10;
            y += 6;
        }
        g.rect(x, y, r[0], r[1], rx, PAPER, LINE);
        if (document) docMark(g, x, y, r[0], r[1], PAPER);
        else mark(g, x, y, r[0], r[1], PAPER);
    }

    private static void envelope(Svg g, double ratio) {
        double[] r = fit(ratio, 260, 150);
        double x = (W - r[0]) / 2;
        double y = (H - r[1]) / 2 - 6;
        g.rect(x, y, r[0], r[1], 2, PAPER, LINE);
        g.path("M" + n(x) + "," + n(y) + " L" + n(x + r[0] / 2) + "," + n(y + r[1] * 0.55) + " L" + n(x + r[0]) + "," + n(y),
            "none", LINE, 1.5);
        double s = Math.min(r[0], r[1]) * 0.16;
        g.circle(x + s * 1.4, y + r[1] - s * 1.6, s * 0.55, ink(PAPER));
        g.bar(x + s * 2.3, y + r[1] - s * 1.75, r[0] * 0.25, s * 0.3, ink(PAPER));
    }

    private static void notepad(Svg g, double ratio) {
        double[] r = fit(ratio, 220, 210);
        double x = (W - r[0]) / 2;
        double y = (H - r[1]) / 2 - 4;
        for (int i = 3; i >= 1; i--) g.rect(x + i * 2, y + i * 3, r[0], r[1], 2, PAPER_BACK, LINE);
        g.rect(x, y, r[0], r[1], 2, PAPER, LINE);
        g.rect(x, y, r[0], 10, 2, STEEL, "none");
        docMark(g, x, y + 8, r[0], r[1] - 8, PAPER);
    }

    private static void brochure(Svg g) {
        double top = 46;
        double bottom = 236;
        double[] xs = {92, 164, 236, 308};
        double[] lift = {0, 14, 0, 14};
        for (int i = 0; i < 3; i++) {
            String fill = i == 1 ? PAPER_BACK : PAPER;
            g.path("M" + n(xs[i]) + "," + n(top + lift[i]) + " L" + n(xs[i + 1]) + "," + n(top + lift[i + 1])
                + " L" + n(xs[i + 1]) + "," + n(bottom - lift[i + 1]) + " L" + n(xs[i]) + "," + n(bottom - lift[i]) + " Z",
                fill, LINE, 1.2);
        }
        mark(g, xs[2] + 6, top + 20, 60, 150, PAPER);
        g.bar(xs[0] + 10, top + 40, 48, 5, ink(PAPER));
        g.bar(xs[0] + 10, top + 52, 36, 5, ink(PAPER));
    }

    private static void sticker(Svg g) {
        g.rect(110, 34, 180, 200, 6, PAPER_BACK, LINE);
        g.rect(140, 64, 120, 120, 34, PAPER, LINE);
        g.rect(148, 72, 104, 104, 28, "#E4E7EB", "none");
        mark(g, 148, 72, 104, 104, "#E4E7EB");
        g.path("M260,154 Q252,170 236,184 L260,184 Z", PAPER_BACK, LINE, 1);
    }

    /** A ballpoint pen lying across, its barrel the engraved strip. */
    private static void pen(Svg g, String c) {
        g.path("M84,146 L64,150 L84,154 Z", STEEL, LINE, 1);
        g.rect(84, 138, 40, 24, 6, STEEL, LINE);
        g.rect(122, 136, 196, 28, 10, c, edge(c));
        g.rect(316, 140, 30, 20, 6, STEEL, LINE);
        g.rect(250, 126, 70, 8, 3, STEEL, LINE);
        mark(g, 140, 140, 104, 20, c);
    }

    /** A flat acrylic charm on a split ring and chain. */
    private static void keychain(Svg g, double ratio) {
        g.circle(200, 46, 16, "none");
        g.path("M200,30 a16,16 0 1,0 0.1,0", "none", STEEL, 4);
        g.path("M200,62 L200,84", "none", STEEL, 3);
        double w = ratio >= 1 ? 140 : 140 * ratio;
        double h = ratio >= 1 ? 140 / ratio : 140;
        double x = 200 - w / 2, y = 88;
        g.rect(x, y, w, h, 14, PAPER, LINE);
        g.circle(200, y + 10, 5, PAPER_BACK);
        mark(g, x + 10, y + 20, w - 20, h - 30, PAPER);
    }

    private static void jarLabel(Svg g, double ratio) {
        g.rect(158, 40, 84, 22, 4, STEEL, "none");
        g.rect(146, 60, 108, 186, 22, "#E9EDF0", LINE);
        double w = 108;
        double h = Math.min(110, w / Math.max(ratio, 0.5));
        double y = 150 - h / 2 + 10;
        g.rect(146, y, w, h, 2, PAPER, LINE);
        mark(g, 146, y, w, h, PAPER);
    }

    // ── signage and events ──

    private static void rollUp(Svg g, double ratio) {
        double h = 214;
        double w = Math.max(70, Math.min(130, h * ratio));
        double x = (W - w) / 2;
        g.rect(x, 22, w, h, 1, PAPER, LINE);
        g.rect(x - 4, 18, w + 8, 6, 2, STEEL, "none");
        g.rect(x - 14, 236, w + 28, 12, 4, STEEL, "none");
        posterMark(g, x, 22, w, h, PAPER);
    }

    private static void windowDecal(Svg g, double ratio) {
        g.rect(70, 26, 260, 222, 4, "#DCE3E8", "#9AA4AE");
        g.rect(196, 26, 8, 222, 0, "#9AA4AE", "none");
        double[] r = fit(ratio, 104, 120);
        double x = 82 + (110 - r[0]) / 2;
        g.rect(x, 70, r[0], r[1], 3, PAPER, LINE);
        mark(g, x, 70, r[0], r[1], PAPER);
    }

    private static void aFrame(Svg g, double ratio) {
        g.path("M148,30 L252,30 L282,248 L118,248 Z", STEEL, "none", 0);
        double w = 128;
        double h = Math.min(190, w / Math.max(ratio, 0.4));
        double x = (W - w) / 2;
        g.rect(x, 44, w, h, 1, PAPER, LINE);
        posterMark(g, x, 44, w, h, PAPER);
    }

    private static void vinylBanner(Svg g, double ratio) {
        double[] r = fit(ratio, 300, 150);
        double x = (W - r[0]) / 2;
        double y = (H - r[1]) / 2 - 10;
        g.path("M20," + n(y - 10) + " L" + n(x + 6) + "," + n(y + 6), "none", STEEL, 1.5);
        g.path("M380," + n(y - 10) + " L" + n(x + r[0] - 6) + "," + n(y + 6), "none", STEEL, 1.5);
        g.rect(x, y, r[0], r[1], 2, PAPER, LINE);
        for (double ex : new double[]{x + 6, x + r[0] / 2, x + r[0] - 6}) {
            g.circle(ex, y + 6, 3, STEEL);
            g.circle(ex, y + r[1] - 6, 3, STEEL);
        }
        mark(g, x, y, r[0], r[1], PAPER);
    }

    private static void deskSign(Svg g, double ratio) {
        double[] r = fit(ratio, 240, 120);
        double x = (W - r[0]) / 2;
        double y = 214 - r[1];
        g.rect(x + 6, y + 6, r[0], r[1], 3, "#DCE3E8", "none");
        g.rect(x, y, r[0], r[1], 3, PAPER, LINE);
        g.rect(x + 20, 220, r[0] - 40, 12, 3, STEEL, "none");
        mark(g, x, y, r[0], r[1], PAPER);
    }

    private static void tablecloth(Svg g) {
        g.path("M86,96 L314,96 L344,128 L56,128 Z", PAPER_BACK, LINE, 1.2);
        g.rect(56, 128, 288, 118, 2, PAPER, LINE);
        mark(g, 56, 128, 288, 118, PAPER);
    }

    private static void lanyard(Svg g) {
        g.path("M150,10 L186,150 M250,10 L214,150", "none", "#8C95A0", 12);
        g.rect(188, 146, 24, 16, 3, STEEL, "none");
        g.rect(160, 162, 80, 92, 6, PAPER, LINE);
        g.rect(188, 168, 24, 5, 2, PAPER_BACK, LINE);
        mark(g, 160, 176, 80, 76, PAPER);
    }

    private static void nameBadge(Svg g, double ratio) {
        double[] r = fit(ratio, 210, 150);
        double x = (W - r[0]) / 2;
        double y = (H - r[1]) / 2;
        g.rect(x, y, r[0], r[1], 8, PAPER, LINE);
        g.rect(x + r[0] / 2 - 24, y - 8, 48, 10, 4, STEEL, "none");
        double s = r[1] * 0.18;
        g.circle(x + s * 1.6, y + r[1] / 2, s, ink(PAPER));
        g.bar(x + s * 3.2, y + r[1] / 2 - s * 0.6, r[0] * 0.45, s * 0.4, ink(PAPER));
        g.bar(x + s * 3.2, y + r[1] / 2 + s * 0.2, r[0] * 0.3, s * 0.32, ink(PAPER));
    }

    // ── apparel ──

    private static void tee(Svg g, String c) {
        g.path("M152,34 L114,48 L74,94 L104,124 L128,106 L128,250 L272,250 L272,106 L296,124 L326,94 L286,48 L248,34"
            + " Q200,64 152,34 Z", c, edge(c), 1.5);
        g.path("M152,34 Q200,64 248,34", "none", edge(c), 3);
        mark(g, 166, 82, 68, 82, c);
    }

    private static void hoodie(Svg g, String c) {
        g.path("M150,46 L118,58 L86,140 L80,236 L106,240 L128,138 L128,252 L272,252 L272,138 L294,240 L320,236"
            + " L314,140 L282,58 L250,46 Z", c, edge(c), 1.5);
        g.path("M150,48 Q148,14 200,12 Q252,14 250,48 Q200,80 150,48 Z", shade(c), edge(c), 1.5);
        g.rect(160, 196, 80, 40, 10, shade(c), edge(c));
        mark(g, 168, 90, 64, 70, c);
    }

    private static void cap(Svg g, String c) {
        g.path("M108,186 A92,116 0 0 1 292,186 Z", c, edge(c), 1.5);
        g.path("M200,70 L200,186", "none", edge(c), 1);
        g.path("M96,186 Q200,170 304,186 Q330,196 318,212 Q200,196 82,212 Q70,196 96,186 Z", shade(c), edge(c), 1.5);
        g.circle(200, 70, 5, shade(c));
        mark(g, 150, 104, 100, 62, c);
    }

    private static void tote(Svg g, String c) {
        g.path("M168,104 C168,26 232,26 232,104", "none", shade(c), 9);
        g.rect(126, 100, 148, 152, 2, c, edge(c));
        mark(g, 146, 126, 108, 108, c);
    }

    private static void apron(Svg g, String c) {
        g.path("M166,58 Q200,6 234,58", "none", shade(c), 6);
        g.path("M120,122 L58,138 M280,122 L342,138", "none", shade(c), 5);
        g.path("M166,56 L234,56 L236,112 Q282,118 286,250 L114,250 Q118,118 164,112 Z", c, edge(c), 1.5);
        g.rect(150, 186, 100, 40, 3, shade(c), edge(c));
        mark(g, 168, 70, 64, 92, c);
    }

    // ── drinkware and packaging ──

    private static void mug(Svg g, String c) {
        g.path("M262,104 C318,104 318,206 262,200", "none", edge(c), 20);
        g.path("M262,104 C318,104 318,206 262,200", "none", c, 14);
        g.rect(132, 70, 132, 176, 10, c, edge(c));
        g.ellipse(198, 72, 66, 8, shade(c));
        mark(g, 142, 96, 112, 128, c);
    }

    private static void bottle(Svg g, String c) {
        g.rect(180, 24, 40, 26, 6, STEEL, "none");
        g.path("M184,50 L216,50 L216,74 Q244,86 244,112 L244,238 Q244,250 232,250 L168,250 Q156,250 156,238"
            + " L156,112 Q156,86 184,74 Z", c, edge(c), 1.5);
        mark(g, 160, 120, 80, 100, c);
    }

    private static void tumbler(Svg g, String c) {
        g.rect(144, 34, 112, 22, 8, STEEL, "none");
        g.path("M150,56 L250,56 L238,250 L162,250 Z", c, edge(c), 1.5);
        mark(g, 160, 92, 80, 112, c);
    }

    private static void cupSleeve(Svg g, String sleeve) {
        g.rect(144, 36, 112, 18, 6, PAPER_BACK, LINE);
        g.path("M150,54 L250,54 L236,250 L164,250 Z", PAPER, LINE, 1.5);
        g.path("M146,112 L254,112 L245,196 L155,196 Z", sleeve, edge(sleeve), 1.5);
        mark(g, 156, 116, 88, 76, sleeve);
    }

    private static void shoppingBag(Svg g, String c) {
        g.path("M164,92 C164,30 214,30 214,92", "none", shade(c), 6);
        g.path("M262,84 L296,100 L296,252 L262,252 Z", shade(c), edge(c), 1.2);
        g.rect(118, 84, 144, 168, 1, c, edge(c));
        mark(g, 118, 100, 144, 140, c);
    }

    private static void mailerBox(Svg g, String c) {
        g.path("M200,46 L330,94 L200,142 L70,94 Z", c, edge(c), 1.5);
        g.path("M70,94 L200,142 L200,250 L70,202 Z", shade(c), edge(c), 1.5);
        g.path("M330,94 L200,142 L200,250 L330,202 Z", shade(shade(c)), edge(c), 1.5);
        g.raw("<g transform=\"matrix(1,0.37,-1,0.37,200,46)\">");
        mark(g, 18, 18, 104, 104, c);
        g.raw("</g>");
    }

    private static void tissue(Svg g) {
        g.path("M90,40 L310,40 L310,244 L90,244 Z", PAPER, LINE, 1.2);
        for (int row = 0; row < 5; row++) {
            for (int col = 0; col < 6; col++) {
                g.circle(112 + col * 36 + (row % 2) * 18, 64 + row * 40, 6, ink(PAPER));
            }
        }
        g.path("M310,180 L246,244 L310,244 Z", PAPER_BACK, LINE, 1.2);
    }

    // ── books and wall art ──

    private static void book(Svg g) {
        g.rect(156, 34, 120, 214, 2, PAPER_BACK, LINE);
        g.rect(146, 30, 120, 214, 3, "#3B4048", "none");
        g.rect(146, 30, 12, 214, 2, "#2C3036", "none");
        mark(g, 160, 40, 104, 170, "#3B4048");
    }

    private static void framed(Svg g, double ratio, String frame) {
        double[] r = fit(ratio, 170, 220);
        double x = (W - r[0]) / 2;
        double y = (H - r[1]) / 2 - 6;
        g.rect(x - 12, y - 12, r[0] + 24, r[1] + 24, 2, frame, edge(frame));
        g.rect(x, y, r[0], r[1], 0, PAPER, LINE);
        g.rect(x + 16, y + 16, r[0] - 32, r[1] - 32, 0, "#E4E7EB", "none");
        mark(g, x + 16, y + 16, r[0] - 32, r[1] - 32, "#E4E7EB");
    }

    private static void canvas(Svg g, double ratio) {
        double[] r = fit(ratio, 240, 190);
        double x = (W - r[0]) / 2 - 6;
        double y = (H - r[1]) / 2 - 8;
        g.path("M" + n(x + r[0]) + "," + n(y) + " L" + n(x + r[0] + 12) + "," + n(y + 8) + " L" + n(x + r[0] + 12) + ","
            + n(y + r[1] + 8) + " L" + n(x + r[0]) + "," + n(y + r[1]) + " Z", "#D9DDE2", LINE, 1);
        g.rect(x, y, r[0], r[1], 1, "#E4E7EB", LINE);
        mark(g, x, y, r[0], r[1], "#E4E7EB");
    }

    // ── the neutral "your design" marks ──

    /** A centred mark and two bars: where a logo and a line of text would go. */
    private static void mark(Svg g, double x, double y, double w, double h, String on) {
        String ink = ink(on);
        double s = Math.min(w, h);
        double cy = y + h * 0.42;
        g.circle(x + w / 2, cy, s * 0.14, ink);
        double bh = Math.max(3, s * 0.055);
        g.bar(x + w / 2 - w * 0.22, cy + s * 0.24, w * 0.44, bh, ink);
        g.bar(x + w / 2 - w * 0.14, cy + s * 0.24 + bh * 2, w * 0.28, bh, ink);
    }

    /** A headline block over a picture block: the shape of a poster or banner. */
    private static void posterMark(Svg g, double x, double y, double w, double h, String on) {
        String ink = ink(on);
        g.circle(x + w / 2, y + h * 0.14, w * 0.12, ink);
        g.bar(x + w * 0.15, y + h * 0.26, w * 0.7, Math.max(4, h * 0.04), ink);
        g.bar(x + w * 0.25, y + h * 0.33, w * 0.5, Math.max(3, h * 0.025), ink);
        g.rect(x + w * 0.12, y + h * 0.42, w * 0.76, h * 0.42, 2, ink, "none");
    }

    /** A letterhead: a small mark top left and text lines down the page. */
    private static void docMark(Svg g, double x, double y, double w, double h, String on) {
        String ink = ink(on);
        double s = Math.min(w, h);
        double pad = s * 0.1;
        g.circle(x + pad + s * 0.05, y + pad + s * 0.05, s * 0.05, ink);
        g.bar(x + pad + s * 0.14, y + pad + s * 0.03, w * 0.25, Math.max(2.5, s * 0.025), ink);
        double lh = Math.max(2, s * 0.018);
        int lines = Math.max(1, (int) ((h - pad * 4) / (lh * 4.5)));
        for (int i = 0; i < Math.min(lines, 9); i++) {
            double ly = y + pad * 2.6 + i * lh * 4.5;
            g.bar(x + pad, ly, (w - pad * 2) * (i % 3 == 2 ? 0.6 : 0.9), lh, ink);
        }
    }

    // ── colour and geometry ──

    /** A soft mark colour that reads on {@code fill}: dark on light surfaces, light on dark ones. */
    static String ink(String fill) {
        return luminance(fill) > 0.45 ? "#000000\" fill-opacity=\"0.13" : "#FFFFFF\" fill-opacity=\"0.30";
    }

    private static String edge(String fill) {
        return luminance(fill) > 0.45 ? "#B4BAC2" : "#15171A";
    }

    /** The surface a little darker: side panels, hoods, pockets, brims. */
    static String shade(String hex) {
        int[] c = rgb(hex);
        return String.format(Locale.ROOT, "#%02X%02X%02X", (int) (c[0] * 0.86), (int) (c[1] * 0.86), (int) (c[2] * 0.86));
    }

    static double luminance(String hex) {
        int[] c = rgb(hex);
        return (0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]) / 255.0;
    }

    private static int[] rgb(String hex) {
        String h = hex.startsWith("#") ? hex.substring(1) : hex;
        if (!h.matches("[0-9A-Fa-f]{6}")) return new int[]{200, 200, 200};
        return new int[]{Integer.parseInt(h.substring(0, 2), 16), Integer.parseInt(h.substring(2, 4), 16),
            Integer.parseInt(h.substring(4, 6), 16)};
    }

    /** The largest {w, h} with aspect {@code ratio} inside {@code maxW × maxH}. */
    static double[] fit(double ratio, double maxW, double maxH) {
        double r = ratio > 0 ? ratio : 1;
        double w = maxW;
        double h = w / r;
        if (h > maxH) {
            h = maxH;
            w = h * r;
        }
        // keep very thin products (a lanyard strip) visible
        return new double[]{Math.max(w, 24), Math.max(h, 24)};
    }

    static String n(double v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    /** A tiny SVG builder: numbers and fixed colours only. */
    private static final class Svg {
        private final StringBuilder b = new StringBuilder(4096);

        Svg() {
            b.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ").append(n(W)).append(' ').append(n(H))
                .append("\" width=\"").append(n(W)).append("\" height=\"").append(n(H)).append("\">");
        }

        void rect(double x, double y, double w, double h, double rx, String fill, String stroke) {
            b.append("<rect x=\"").append(n(x)).append("\" y=\"").append(n(y)).append("\" width=\"").append(n(w))
                .append("\" height=\"").append(n(h)).append("\" rx=\"").append(n(rx)).append("\" fill=\"").append(fill)
                .append("\" stroke=\"").append(stroke).append("\" stroke-width=\"1.2\"/>");
        }

        void bar(double x, double y, double w, double h, String fill) {
            rect(x, y, w, h, h / 2, fill, "none");
        }

        void circle(double cx, double cy, double r, String fill) {
            b.append("<circle cx=\"").append(n(cx)).append("\" cy=\"").append(n(cy)).append("\" r=\"").append(n(r))
                .append("\" fill=\"").append(fill).append("\"/>");
        }

        void ellipse(double cx, double cy, double rx, double ry, String fill) {
            b.append("<ellipse cx=\"").append(n(cx)).append("\" cy=\"").append(n(cy)).append("\" rx=\"").append(n(rx))
                .append("\" ry=\"").append(n(ry)).append("\" fill=\"").append(fill).append("\"/>");
        }

        void path(String d, String fill, String stroke, double width) {
            b.append("<path d=\"").append(d).append("\" fill=\"").append(fill).append("\" stroke=\"").append(stroke)
                .append("\" stroke-width=\"").append(n(width)).append("\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>");
        }

        void shadow(double cx, double cy, double rx, double ry) {
            b.append("<ellipse cx=\"").append(n(cx)).append("\" cy=\"").append(n(cy)).append("\" rx=\"").append(n(rx))
                .append("\" ry=\"").append(n(ry)).append("\" fill=\"#000000\" fill-opacity=\"0.10\"/>");
        }

        void raw(String s) {
            b.append(s);
        }

        String done() {
            return b.append("</svg>").toString();
        }
    }
}
