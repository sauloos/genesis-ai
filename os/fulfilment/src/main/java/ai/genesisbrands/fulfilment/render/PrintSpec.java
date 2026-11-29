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
 * transparent, printAreas: [{key, x, y, w, h}] }}. Only {@code trim} is required. Defaults:
 * {@code unit} mm; {@code bleed} 3 mm for a physical unit and 0 for {@code px}; {@code safe} 3 mm
 * (physical) or 5% of the short side ({@code px}); {@code dpi} 300; {@code colourMode} CMYK
 * (physical) or RGB ({@code px}); {@code cropMarks} on when there is bleed; {@code printFile}
 * {@code pdf}.
 *
 * @param layout      the layout family name ({@link LayoutFamily}), or null to use the asset kind's
 * @param printFile   {@code pdf}, or {@code png} for products printed from a raster file (apparel,
 *                    mugs, stickers) at {@link #dpi()}
 * @param transparent true when the design has no background (merch art on a garment)
 */
public record PrintSpec(double trimW, double trimH, Unit unit, double bleed, double safe, int dpi,
                        String colourMode, boolean cropMarks, String layout, String printFile,
                        boolean transparent, List<PrintArea> printAreas) {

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

    /** A named printable region, in spec units, relative to the trim's top-left corner. */
    public record PrintArea(String key, double x, double y, double w, double h) {}

    public PrintSpec {
        if (!(trimW > 0) || !(trimH > 0)) throw new IllegalArgumentException("Print spec trim must be positive");
        if (bleed < 0 || safe < 0) throw new IllegalArgumentException("Print spec bleed and safe cannot be negative");
        if (2 * safe >= Math.min(trimW, trimH)) throw new IllegalArgumentException("Print spec safe zone leaves no live area");
        if (dpi <= 0) throw new IllegalArgumentException("Print spec dpi must be positive");
        printAreas = printAreas == null ? List.of() : List.copyOf(printAreas);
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
        double safe = n.has("safe") ? n.get("safe").asDouble()
            : (digital ? Math.round(Math.min(w, h) * 0.05) : 3.0 / unit.toMm(1));
        int dpi = n.has("dpi") ? n.get("dpi").asInt() : 300;
        String colour = text(n, "colourMode");
        if (colour == null) colour = digital ? "RGB" : "CMYK";
        boolean marks = n.has("cropMarks") ? n.get("cropMarks").asBoolean() : (!digital && bleed > 0);
        if (digital) marks = false;
        List<PrintArea> areas = new ArrayList<>();
        JsonNode pa = n.get("printAreas");
        if (pa != null && pa.isArray()) {
            for (JsonNode a : pa) {
                areas.add(new PrintArea(text(a, "key"), a.path("x").asDouble(), a.path("y").asDouble(),
                    a.path("w").asDouble(), a.path("h").asDouble()));
            }
        }
        return new PrintSpec(w, h, unit, bleed, safe, dpi, colour.toUpperCase(Locale.ROOT), marks,
            text(n, "layout"), text(n, "printFile"), n.path("transparent").asBoolean(false), areas);
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }
}
