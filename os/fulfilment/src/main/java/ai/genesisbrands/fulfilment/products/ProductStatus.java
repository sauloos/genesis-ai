package ai.genesisbrands.fulfilment.products;

import ai.genesisbrands.fulfilment.ClientResource;

import java.util.Map;

/**
 * The status a client sees on a product, derived from the order workflow underneath so the proof
 * and order steps keep their own states:
 * <ul>
 *   <li>{@code RETIRED}: the client retired it.</li>
 *   <li>{@code ORDERED}: it has been ordered.</li>
 *   <li>{@code INCLUDED}: it came free with the package (a starter-kit perk) and is not ordered yet.</li>
 *   <li>{@code READY}: there is a proof to approve, or it is approved and can be ordered.</li>
 *   <li>{@code DRAFT}: still being set up.</li>
 * </ul>
 */
public final class ProductStatus {

    public static final String DRAFT = "DRAFT";
    public static final String READY = "READY";
    public static final String INCLUDED = "INCLUDED";
    public static final String ORDERED = "ORDERED";
    public static final String RETIRED = "RETIRED";

    private ProductStatus() {}

    public static String of(ClientResource r, Map<String, Object> options) {
        if (r.getRetiredAt() != null) return RETIRED;
        String s = r.getStatus() == null ? "" : r.getStatus();
        if (ClientResource.ORDERED.equals(s)) return ORDERED;
        if (freeQty(options) > 0) return INCLUDED;
        if (ClientResource.PROOF_READY.equals(s) || ClientResource.APPROVED.equals(s)) return READY;
        return DRAFT;
    }

    /** The free quantity a starter-kit perk carries, 0 without one. */
    public static int freeQty(Map<String, Object> options) {
        if (options == null || options.get("kitItemId") == null) return 0;
        return options.get("freeQty") instanceof Number n ? Math.max(0, n.intValue()) : 0;
    }
}
