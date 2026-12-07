package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.service.ClientWorkItem;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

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
 * @param thumbnailUrl a real preview image for the gallery tile, or null (the tile then uses
 *                    {@code previewUrl}, {@code inlineSvg} or a kind icon)
 * @param updatedAt   when it last changed, or null
 * @param meta        small facts to show (format, pages, size); empty when none
 * @param offer       for a locked deliverable: price and link to unlock it, or null
 * @param mockups     the design on photos of the product it will be printed on (print entries), in order;
 *                    empty when the product has no photos yet
 * @param mockupColours colours the mockups can be shown in ({@code ?colour=key})
 * @param mockupTurns  for a wrapped product (a mug), the angles it can be turned to ({@code ?turn=deg}); else empty
 * @param printKind   for a deliverable printed as it is (a finished book), the asset kind print
 *                    templates accept it under ({@code printSpec.accepts}); else null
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
    boolean chosen,
    String thumbnailUrl,
    Instant updatedAt,
    Map<String, String> meta,
    ClientWorkItem.Offer offer,
    List<String> mockups,
    List<Colour> mockupColours,
    List<Integer> mockupTurns,
    String printKind
) {
    public LibraryEntry {
        meta = meta == null ? Map.of() : Map.copyOf(meta);
        mockups = mockups == null ? List.of() : List.copyOf(mockups);
        mockupColours = mockupColours == null ? List.of() : List.copyOf(mockupColours);
        mockupTurns = mockupTurns == null ? List.of() : List.copyOf(mockupTurns);
    }

    /** The shape before print kinds; not printed as it is. */
    public LibraryEntry(String id, String source, String label, String kind, String stage, String group,
                        String previewUrl, String inlineSvg, List<Format> formats, String derivedFrom,
                        List<String> children, Price fromPrice, String templateId, boolean ready, boolean locked,
                        String workItemId, String direction, List<Integer> versions, boolean chosen,
                        String thumbnailUrl, Instant updatedAt, Map<String, String> meta, ClientWorkItem.Offer offer,
                        List<String> mockups, List<Colour> mockupColours, List<Integer> mockupTurns) {
        this(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats, derivedFrom, children,
            fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen, thumbnailUrl, updatedAt,
            meta, offer, mockups, mockupColours, mockupTurns, null);
    }

    /** The shape before turns; a product that does not wrap has none. */
    public LibraryEntry(String id, String source, String label, String kind, String stage, String group,
                        String previewUrl, String inlineSvg, List<Format> formats, String derivedFrom,
                        List<String> children, Price fromPrice, String templateId, boolean ready, boolean locked,
                        String workItemId, String direction, List<Integer> versions, boolean chosen,
                        String thumbnailUrl, Instant updatedAt, Map<String, String> meta, ClientWorkItem.Offer offer,
                        List<String> mockups, List<Colour> mockupColours) {
        this(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats, derivedFrom, children,
            fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen, thumbnailUrl, updatedAt,
            meta, offer, mockups, mockupColours, List.of());
    }

    /** A colour the product is sold in: adding {@code ?colour=key} to a mockup URL shows it in that colour. */
    public record Colour(String key, String label, String hex) {}

    /** The shape before mockup colours; they stay empty. */
    public LibraryEntry(String id, String source, String label, String kind, String stage, String group,
                        String previewUrl, String inlineSvg, List<Format> formats, String derivedFrom,
                        List<String> children, Price fromPrice, String templateId, boolean ready, boolean locked,
                        String workItemId, String direction, List<Integer> versions, boolean chosen,
                        String thumbnailUrl, Instant updatedAt, Map<String, String> meta, ClientWorkItem.Offer offer,
                        List<String> mockups) {
        this(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats, derivedFrom, children,
            fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen, thumbnailUrl, updatedAt,
            meta, offer, mockups, List.of());
    }

    /** The shape before mockups; they stay empty. */
    public LibraryEntry(String id, String source, String label, String kind, String stage, String group,
                        String previewUrl, String inlineSvg, List<Format> formats, String derivedFrom,
                        List<String> children, Price fromPrice, String templateId, boolean ready, boolean locked,
                        String workItemId, String direction, List<Integer> versions, boolean chosen,
                        String thumbnailUrl, Instant updatedAt, Map<String, String> meta, ClientWorkItem.Offer offer) {
        this(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats, derivedFrom, children,
            fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen, thumbnailUrl, updatedAt,
            meta, offer, List.of());
    }

    /** The shape before thumbnails, dates and offers; those stay empty. */
    public LibraryEntry(String id, String source, String label, String kind, String stage, String group,
                        String previewUrl, String inlineSvg, List<Format> formats, String derivedFrom,
                        List<String> children, Price fromPrice, String templateId, boolean ready, boolean locked,
                        String workItemId, String direction, List<Integer> versions, boolean chosen) {
        this(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats, derivedFrom, children,
            fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen, null, null, Map.of(), null);
    }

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
    public record Format(String key, String mime, String url, String label) {
        public Format(String key, String mime, String url) {
            this(key, mime, url, null);
        }
    }

    /** A price the client sees. */
    public record Price(BigDecimal amount, String currency) {}

    public LibraryEntry withChildren(List<String> kids) {
        return new LibraryEntry(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats,
            derivedFrom, kids, fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen,
            thumbnailUrl, updatedAt, meta, offer, mockups, mockupColours, mockupTurns, printKind);
    }

    /** The same entry with product mockups; the tile then shows the first one. */
    public LibraryEntry withMockups(List<String> urls) {
        return withMockups(urls, List.of());
    }

    /** As {@link #withMockups(List)}, with the colours the mockups can be shown in. */
    public LibraryEntry withMockups(List<String> urls, List<Colour> colours) {
        return withMockups(urls, colours, List.of());
    }

    /**
     * As above for a product printed as a wrap: {@code turns} are the angles (degrees) it can be
     * turned to; adding {@code ?turn=deg} to a mockup URL shows that side.
     */
    public LibraryEntry withMockups(List<String> urls, List<Colour> colours, List<Integer> turns) {
        if (urls == null || urls.isEmpty()) return this;
        return new LibraryEntry(id, source, label, kind, stage, group, previewUrl, inlineSvg, formats,
            derivedFrom, children, fromPrice, templateId, ready, locked, workItemId, direction, versions, chosen,
            urls.get(0), updatedAt, meta, offer, urls, colours, turns, printKind);
    }
}
