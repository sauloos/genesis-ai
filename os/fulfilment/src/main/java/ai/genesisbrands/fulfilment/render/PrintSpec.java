package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A parsed {@code PrintTemplate.printSpecJson}. Every length is in the spec's own {@link #unit()}.
 * <p>
 * Shape: {@code { trim: {w, h, unit}, bleed, safe, dpi, colourMode, cropMarks, layout, printFile,
 * transparent, shape, printAreas: [{key, x, y, w, h, label, panels: [{key, label, x, w}], face, circumference}] }}.
 * Each trim-sized print area is one printed side ({@link #faces()}). Only {@code trim} is required. Defaults:
 * {@code unit} mm; {@code bleed} 3 mm for a physical unit and 0 for {@code px}; {@code safe} 3 mm
 * capped at 12% of the short side (physical) or 5% of the short side ({@code px}); {@code dpi} 300; {@code colourMode} CMYK
 * (physical) or RGB ({@code px}); {@code cropMarks} on when there is bleed; {@code printFile}
 * {@code pdf}.
 *
 * @param layout      the layout family name ({@link LayoutFamily}), or null to use the asset kind's
 * @param printFile   {@code pdf}, or {@code png} for products printed from a raster file (apparel,
 *                    mugs, stickers) at {@link #dpi()}
 * @param transparent true when the design has no background (merch art on a garment)
 * @param shape       {@code circle} for a product cut round (a round label, a round key chain): the
 *                    design is clipped to the circle and its safe area defaults to the square inside
 *                    it; null for a rectangle
 */
public record PrintSpec(double trimW, double trimH, Unit unit, double bleed, double safe, int dpi,
                        String colourMode, boolean cropMarks, String layout, String printFile,
                        boolean transparent, String shape, List<PrintArea> printAreas) {

    /** Units a spec may use, with millimetres per unit. {@code px} is a CSS pixel (1/96 in). */
    public enum Unit {
        MM(1.0), IN(25.4), PT(25.4 / 72.0), PX(25.4 / 96.0);

        private final double mmPerUnit;

        Unit(double mmPerUnit) {
            this.mmPerUnit = mmPerUnit;
        }

        public double toMm(double value) {
            return value * mmPerUnit;
        }

        static Unit parse(String s) {
            if (s == null || s.isBlank()) return MM;
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "mm" -> MM;
                case "in", "inch", "inches" -> IN;
                case "pt" -> PT;
                case "px" -> PX;
                default -> throw new IllegalArgumentException("Unknown print spec unit: " + s);
            };
        }
    }

    /**
     * A named printable region, in spec units, relative to the trim's top-left corner.
     *
     * @param label         what the client calls it ("Inside", "Back")
     * @param panels        the folded panels it is made of, left to right (empty when flat)
     * @param face          false for a region that is not a printed side of its own (a book's pages)
     * @param circumference the product's circumference, for a design that wraps round a mug or
     *                      bottle; 0 when it does not wrap
     */
    public record PrintArea(String key, double x, double y, double w, double h, String label, List<Panel> panels,
                            boolean face, double circumference) {
        public PrintArea {
            panels = panels == null ? List.of() : List.copyOf(panels);
        }

        public PrintArea(String key, double x, double y, double w, double h) {
            this(key, x, y, w, h, null, List.of(), true, 0);
        }
    }

    /** One folded panel of a side: from {@code x} across {@code w}, full height, in spec units. */
    public record Panel(String key, String label, double x, double w) {}

    /**
     * One physical side of the product (a page of the print PDF): a two-sided card has a front
     * and a back, a tri-fold an outside and an inside, each with three panels.
     */
    public record Face(String key, String label, List<Panel> panels) {
        public boolean folded() {
            return panels.size() > 1;
        }
    }

    /**
     * The sides this spec prints, in page order: every print area the size of the trim (within
     * 1%) that is a face. A spec with none, or whose areas are smaller regions on a garment, has
     * one face, the trim.
     */
    public List<Face> faces() {
        List<Face> out = new ArrayList<>();
        for (PrintArea a : printAreas) {
            if (!a.face() || a.key() == null) continue;
            if (Math.abs(a.w() - trimW) > trimW * 0.01 || Math.abs(a.h() - trimH) > trimH * 0.01) continue;
            if (out.stream().anyMatch(f -> f.key().equals(a.key()))) continue;
            out.add(new Face(a.key(), a.label() != null ? a.label() : label(a.key()), a.panels()));
        }
        if (out.isEmpty()) {
            String key = printAreas.isEmpty() || printAreas.get(0).key() == null ? "front" : printAreas.get(0).key();
            out.add(new Face(key, label(key), List.of()));
        }
        return List.copyOf(out);
    }

    private static String label(String key) {
        return key.isEmpty() ? key : Character.toUpperCase(key.charAt(0)) + key.substring(1).replace('-', ' ').replace('_', ' ');
    }

    public PrintSpec {
        if (!(trimW > 0) || !(trimH > 0)) throw new IllegalArgumentException("Print spec trim must be positive");
        if (bleed < 0 || safe < 0) throw new IllegalArgumentException("Print spec bleed and safe cannot be negative");
        if (2 * safe >= Math.min(trimW, trimH)) throw new IllegalArgumentException("Print spec safe zone leaves no live area");
        if (dpi <= 0) throw new IllegalArgumentException("Print spec dpi must be positive");
        printAreas = printAreas == null ? List.of() : List.copyOf(printAreas);
        shape = shape == null || shape.isBlank() ? null : shape.trim().toLowerCase(Locale.ROOT);
    }

    /** True for a product cut round. */
    public boolean circle() {
        return "circle".equals(shape);
    }

    /** True for a screen-only spec (pixel units): no bleed, no crop marks, RGB. */
    public boolean digital() {
        return unit == Unit.PX;
    }

    /** True when the print file is a raster PNG at {@link #dpi()} rather than a PDF. */
    public boolean rasterPrintFile() {
        return "png".equalsIgnoreCase(printFile);
    }

    public double trimWmm() { return unit.toMm(trimW); }
    public double trimHmm() { return unit.toMm(trimH); }
    public double bleedMm() { return unit.toMm(bleed); }
    public double safeMm() { return unit.toMm(safe); }

    /** Parses a spec JSON string. */
    public static PrintSpec parse(String json, ObjectMapper mapper) {
        if (json == null || json.isBlank()) throw new IllegalArgumentException("Template has no print spec");
        try {
            return fromNode(mapper.readTree(json));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Print spec is not valid JSON: " + e.getMessage(), e);
        }
    }

    /** Builds a spec from an already-parsed JSON tree. */
    public static PrintSpec fromNode(JsonNode n) {
        JsonNode trim = n == null ? null : n.get("trim");
        if (trim == null || !trim.has("w") || !trim.has("h")) {
            throw new IllegalArgumentException("Print spec needs trim {w, h}");
        }
        Unit unit = Unit.parse(text(trim, "unit"));
        boolean digital = unit == Unit.PX;
        double w = trim.get("w").asDouble();
        double h = trim.get("h").asDouble();
        double physicalDefaultBleed = 3.0 / unit.toMm(1);
        double bleed = n.has("bleed") ? n.get("bleed").asDouble() : (digital ? 0 : physicalDefaultBleed);
        if (digital) bleed = 0;
        // 3 mm in from the trim, but never more than 12% of the short side: on a pen barrel or a
        // narrow label 3 mm would leave almost nothing to design in.
        double safe = n.has("safe") ? n.get("safe").asDouble()
            : (digital ? Math.round(Math.min(w, h) * 0.05) : Math.min(3.0 / unit.toMm(1), Math.min(w, h) * 0.12));
        // A round product keeps its content in the square inside the circle.
        if ("circle".equalsIgnoreCase(text(n, "shape")) && !n.has("safe")) safe = Math.max(safe, Math.min(w, h) * 0.15);
        int dpi = n.has("dpi") ? n.get("dpi").asInt() : 300;
        String colour = text(n, "colourMode");
        if (colour == null) colour = digital ? "RGB" : "CMYK";
        boolean marks = n.has("cropMarks") ? n.get("cropMarks").asBoolean() : (!digital && bleed > 0);
        if (digital) marks = false;
        List<PrintArea> areas = new ArrayList<>();
        JsonNode pa = n.get("printAreas");
        if (pa != null && pa.isArray()) {
            for (JsonNode a : pa) {
                List<Panel> panels = new ArrayList<>();
                JsonNode pn = a.get("panels");
                if (pn != null && pn.isArray()) {
                    for (JsonNode p : pn) {
                        double pw = p.path("w").asDouble();
                        if (text(p, "key") == null || !(pw > 0)) continue;
                        panels.add(new Panel(text(p, "key"), text(p, "label"), p.path("x").asDouble(), pw));
                    }
                }
                areas.add(new PrintArea(text(a, "key"), a.path("x").asDouble(), a.path("y").asDouble(),
                    a.path("w").asDouble(), a.path("h").asDouble(), text(a, "label"), panels,
                    a.path("face").asBoolean(true), a.path("circumference").asDouble(0)));
            }
        }
        return new PrintSpec(w, h, unit, bleed, safe, dpi, colour.toUpperCase(Locale.ROOT), marks,
            text(n, "layout"), text(n, "printFile"), n.path("transparent").asBoolean(false), text(n, "shape"), areas);
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }
}
