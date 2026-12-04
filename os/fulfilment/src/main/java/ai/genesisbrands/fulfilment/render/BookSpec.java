package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.platform.print.CoverDimensions;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The {@code book} section of a print spec: a multi-page product printed from a finished file,
 * sent to the partner as a wraparound cover file and an inside-pages file.
 * <pre>{@code
 * "book": { "minPages": 24, "maxPages": 200, "pageStep": 2,
 *           "coverArea": "cover", "insideArea": "inside",
 *           "spineBaseMm": 4, "spineMmPerPage": 0.1, "coverWrapMm": 17, "boardOverhangMm": 3 }
 * }</pre>
 * The inside pages use the spec's trim and bleed. The cover figures are a fallback for a partner
 * that does not publish its own cover size ({@code PrintPartner.coverDimensions}).
 *
 * @param minPages        fewest inside pages; shorter books are padded with blank pages
 * @param maxPages        most inside pages; longer books are refused
 * @param pageStep        inside pages come in multiples of this
 * @param coverArea       the partner print area of the cover file
 * @param insideArea      the partner print area of the inside-pages file
 * @param spineBaseMm     spine width before any pages (boards, glue)
 * @param spineMmPerPage  spine width added per inside page
 * @param coverWrapMm     cover margin on every outer edge that wraps round the boards
 * @param boardOverhangMm how far the boards stand out past the pages on each outer edge
 */
public record BookSpec(int minPages, int maxPages, int pageStep, String coverArea, String insideArea,
                       double spineBaseMm, double spineMmPerPage, double coverWrapMm, double boardOverhangMm) {

    public BookSpec {
        if (pageStep < 1) pageStep = 1;
        if (minPages < 1) minPages = 1;
        if (maxPages < minPages) throw new IllegalArgumentException("Book maxPages is below minPages");
        coverArea = coverArea == null || coverArea.isBlank() ? "cover" : coverArea;
        insideArea = insideArea == null || insideArea.isBlank() ? "inside" : insideArea;
    }

    /** The spec's book section, or null when it has none (not a book) or cannot be read. */
    public static BookSpec of(String printSpecJson, ObjectMapper mapper) {
        if (printSpecJson == null || printSpecJson.isBlank()) return null;
        try {
            return of(mapper.readTree(printSpecJson).get("book"));
        } catch (Exception e) {
            return null;
        }
    }

    static BookSpec of(JsonNode b) {
        if (b == null || !b.isObject()) return null;
        return new BookSpec(b.path("minPages").asInt(1), b.path("maxPages").asInt(1000), b.path("pageStep").asInt(2),
            text(b, "coverArea"), text(b, "insideArea"), b.path("spineBaseMm").asDouble(0),
            b.path("spineMmPerPage").asDouble(0), b.path("coverWrapMm").asDouble(0), b.path("boardOverhangMm").asDouble(0));
    }

    /** The inside page count a source of {@code pages} inside pages is printed at: padded up to the step and the minimum. */
    public int printedPages(int pages) {
        int n = Math.max(pages, minPages);
        int rem = n % pageStep;
        return rem == 0 ? n : n + pageStep - rem;
    }

    /** The template's own cover size for a page count, when the partner publishes none. */
    public CoverDimensions fallbackCover(double trimWmm, double trimHmm, int pageCount) {
        double spine = spineBaseMm + spineMmPerPage * pageCount;
        double panel = trimWmm + boardOverhangMm + coverWrapMm;
        double height = trimHmm + 2 * boardOverhangMm + 2 * coverWrapMm;
        return new CoverDimensions(2 * panel + spine, height, spine, coverWrapMm);
    }

    private static String text(JsonNode n, String f) {
        JsonNode v = n.get(f);
        return v == null || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }
}
