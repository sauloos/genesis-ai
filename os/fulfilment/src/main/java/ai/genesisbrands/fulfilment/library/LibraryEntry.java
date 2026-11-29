package ai.genesisbrands.fulfilment.library;

import java.math.BigDecimal;
import java.util.List;

/**
 * One card in the client's brand kit: a deliverable the tenant provides, a stored asset or a
 * resource (an asset set up for print). The library API merges all three into this one shape.
 *
 * @param id          stable id; a provider deliverable without its own id gets {@code workItemId:variantKey:index}
 * @param source      {@code deliverable}, {@code asset} or {@code resource}
 * @param label       what the card says
 * @param kind        asset kind ({@code pdf}, {@code image}, {@code business-card}, ...)
 * @param stage       Design | Draft | Ready to order | Ordered | In production | Shipped | Delivered
 * @param group       {@code design} or {@code print} ("Print &amp; merch")
 * @param previewUrl  image URL the client's session authorises, or null
 * @param inlineSvg   a small inline SVG preview (a logo), or null
 * @param formats     downloadable formats
 * @param derivedFrom id of the entry this one was made from, or null
 * @param children    ids of the entries made from this one
 * @param fromPrice   lowest known unit price, or null (no pricing, or not printable)
 * @param templateId  the print template it sits on, or null
 * @param ready       downloadable / usable now
 * @param locked      the package does not include it (deliverables only)
 * @param workItemId  the tenant work item it belongs to (deliverables only), or null
 * @param direction   the variant key it belongs to (deliverables only), or null
 * @param versions    archived version numbers of that variant, newest first
 * @param chosen      the client's chosen variant
 */
public record LibraryEntry(
    String id,
    String source,
    String label,
    String kind,
    String stage,
    String group,
    String previewUrl,
    String inlineSvg,
    List<Format> formats,
    String derivedFrom,
    List<String> children,
    Price fromPrice,
    String templateId,
    boolean ready,
    boolean locked,
    String workItemId,
    String direction,
    List<Integer> versions,
    boolean chosen
) {
    public static final String STAGE_DESIGN = "Design";
    public static final String STAGE_DRAFT = "Draft";
    public static final String STAGE_READY = "Ready to order";
    public static final String STAGE_ORDERED = "Ordered";
    public static final String STAGE_PRODUCTION = "In production";
    public static final String STAGE_SHIPPED = "Shipped";
    public static final String STAGE_DELIVERED = "Delivered";

    public static final String GROUP_DESIGN = "design";
    public static final String GROUP_PRINT = "print";

    /** A downloadable format: {@code url} is a plain GET the session authorises. */
    public record Format(String key, String mime, String url) {}

    /** A price the client sees. */
    public record Price(BigDecimal amount, String currency) {}

    public LibraryEntry withChildren(List<String> kids) {
        return new LibraryEntry(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats,
            derivedFrom, kids, fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen);
    }
}
