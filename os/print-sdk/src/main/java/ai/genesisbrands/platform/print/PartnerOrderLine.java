package ai.genesisbrands.platform.print;

import java.util.Map;

/**
 * One item of a {@link PartnerOrder}.
 *
 * @param lineId      our own line id, echoed back in statuses where the partner supports it
 * @param sku         the partner's product SKU (from the template's per-partner SKU mapping)
 * @param quantity    how many, at least 1
 * @param options     partner attribute values chosen by the client (size, stock, colour), already
 *                    translated to the partner's own keys
 * @param printFiles  print-ready file URLs keyed by print area ({@code front}, {@code back}, ...);
 *                    public, expiring signed links the partner fetches itself
 * @param pageCount   the inside page count of a multi-page product (a book), or null
 */
public record PartnerOrderLine(
    String lineId,
    String sku,
    int quantity,
    Map<String, String> options,
    Map<String, String> printFiles,
    Integer pageCount
) {
    public PartnerOrderLine {
        options = options == null ? Map.of() : Map.copyOf(options);
        // Insertion order matters: partners treat the first file as the front/default side.
        printFiles = printFiles == null ? Map.of()
            : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(printFiles));
    }

    /** A single-page product: no page count. */
    public PartnerOrderLine(String lineId, String sku, int quantity, Map<String, String> options,
                            Map<String, String> printFiles) {
        this(lineId, sku, quantity, options, printFiles, null);
    }
}
