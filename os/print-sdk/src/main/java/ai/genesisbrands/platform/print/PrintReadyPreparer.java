package ai.genesisbrands.platform.print;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Turns an asset's own finished file into the files a print partner needs, for products printed
 * from that file rather than laid out by the platform (a book from a finished PDF). The module that
 * makes the asset kind ships the bean, because it knows how its file is built (which page is the
 * cover, which pages are the inside). The runtime (os/fulfilment) only finds the bean by asset
 * kind, hands it the template's sizes, and stores and links what it returns; it never knows the kind.
 * <p>
 * Plain Java, no Spring: a module implements it as a {@code @Component}.
 */
public interface PrintReadyPreparer {

    /** File roles a preparer returns. The template's spec maps each role to a partner print area. */
    String COVER = "cover";
    String INSIDE = "inside";

    /** True when this bean prepares files for the given asset kind (as stored on the asset). */
    boolean handles(String assetKind);

    /**
     * Prepares the print files. Refuses with {@link IllegalArgumentException}, in words a client
     * can read, when the file cannot be made into this product (wrong orientation, too many pages).
     */
    Prepared prepare(Request request);

    /**
     * What the template asks for.
     *
     * @param assetKind the asset's kind
     * @param source    the asset's file (a PDF)
     * @param trimWmm   the finished inside page width, in mm
     * @param trimHmm   the finished inside page height, in mm
     * @param bleedMm   bleed on each edge of an inside page, in mm
     * @param minPages  the fewest inside pages the product takes
     * @param maxPages  the most inside pages the product takes
     * @param pageStep  inside pages come in multiples of this (2, 4, ...)
     * @param cover     the cover file's size for a given inside page count (the partner's own
     *                  figures where it publishes them, else the template's)
     * @param spine     how the spine is designed, or null to derive it from the file
     */
    record Request(String assetKind, byte[] source, double trimWmm, double trimHmm, double bleedMm,
                   int minPages, int maxPages, int pageStep, IntFunction<CoverDimensions> cover, SpineDesign spine) {
        public Request(String assetKind, byte[] source, double trimWmm, double trimHmm, double bleedMm,
                       int minPages, int maxPages, int pageStep, IntFunction<CoverDimensions> cover) {
            this(assetKind, source, trimWmm, trimHmm, bleedMm, minPages, maxPages, pageStep, cover, null);
        }
    }

    /**
     * The files by role ({@link #COVER}, {@link #INSIDE}), each a PDF, and the inside page count
     * sent to the partner with the order.
     */
    record Prepared(Map<String, byte[]> files, int pageCount) {
        public Prepared {
            files = files == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(files));
        }
    }
}
