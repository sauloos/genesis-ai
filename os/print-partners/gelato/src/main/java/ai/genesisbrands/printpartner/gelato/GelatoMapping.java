package ai.genesisbrands.printpartner.gelato;

import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartnerException;
import ai.genesisbrands.platform.print.ShipTo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Every Gelato field name in one place: our neutral order to Gelato's JSON and back.
 * Every mapping marked VERIFY was written from the public Order API v4 as remembered, not from
 * a live read of dashboard.gelato.com/docs; check it against the docs before going live.
 */
final class GelatoMapping {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GelatoMapping() {}

    /** {@code POST /v4/orders}. orderReferenceId carries our idempotency key. // VERIFY against API docs */
    static String orderBody(PartnerOrder o, boolean draft) {
        ObjectNode n = JSON.createObjectNode();
        n.put("orderType", draft ? "draft" : "order");
        n.put("orderReferenceId", o.idempotencyKey() != null ? o.idempotencyKey() : o.orderId());
        n.put("customerReferenceId", o.orderId());
        n.put("currency", o.currency());
        n.set("items", items(o.lines()));
        if (o.shippingMethod() != null) n.put("shipmentMethodUid", shipmentMethod(o.shippingMethod()));
        n.set("shippingAddress", address(o.shipTo()));
        return n.toString();
    }

    /** {@code POST /v4/orders:quote}. // VERIFY against API docs */
    static String quoteBody(PartnerOrder o) {
        ObjectNode n = JSON.createObjectNode();
        n.put("orderReferenceId", o.orderId() == null ? "quote" : o.orderId());
        n.put("customerReferenceId", o.orderId() == null ? "quote" : o.orderId());
        n.put("currency", o.currency());
        n.put("allowMultipleQuotes", false);
        n.set("recipient", address(o.shipTo()));
        n.set("products", items(o.lines()));
        return n.toString();
    }

    /** {@code POST /v4/orders:search}, to find an order already created under our reference. // VERIFY against API docs */
    static String searchBody(String orderReferenceId) {
        ObjectNode n = JSON.createObjectNode();
        n.putArray("orderReferenceIds").add(orderReferenceId);
        n.put("limit", 1);
        return n.toString();
    }

    private static ArrayNode items(List<PartnerOrderLine> lines) {
        ArrayNode arr = JSON.createArrayNode();
        for (PartnerOrderLine l : lines) {
            ObjectNode i = arr.addObject();
            i.put("itemReferenceId", l.lineId());
            i.put("productUid", l.sku());
            i.put("quantity", l.quantity());
            // Multi-page products (books) need their page count. Gelato's support pages say so;
            // the public OpenAPI mirror lists no such item field. // VERIFY against API docs
            if (l.pageCount() != null) i.put("pageCount", l.pageCount());
            ArrayNode files = i.putArray("files");
            l.printFiles().forEach((area, url) -> {
                ObjectNode f = files.addObject();
                f.put("type", fileType(area));
                f.put("url", url);
            });
        }
        return arr;
    }

    /**
     * {@code GET /v3/products/{productUid}/cover-dimensions?pageCount=N}: the wraparound cover's
     * whole size ({@code wraparoundInsideSize}), its wrap ({@code wraparoundEdgeSize.left}) and its
     * spine ({@code spineSize.width}), in mm. Null when the reply lacks the size or the spine, so
     * the template's own figures are used. Field meanings are read from Gelato's published example,
     * not checked against a live reply. // VERIFY against API docs
     */
    static ai.genesisbrands.platform.print.CoverDimensions coverDimensions(JsonNode n) {
        if (n == null) return null;
        String unit = n.path("measureUnit").asText("mm");
        if (!"mm".equalsIgnoreCase(unit)) return null;
        // Hardcover: wraparoundInsideSize + wraparoundEdgeSize. Softcover and glued brochures:
        // bleedSize, whose thickness is the bleed on every outer edge.
        boolean hard = n.path("wraparoundInsideSize").path("width").isNumber();
        JsonNode whole = hard ? n.path("wraparoundInsideSize") : n.path("bleedSize");
        JsonNode spine = n.path("spineSize");
        if (!whole.path("width").isNumber() || !whole.path("height").isNumber() || !spine.path("width").isNumber()) return null;
        double wrap = hard ? n.path("wraparoundEdgeSize").path("left").asDouble(0) : whole.path("thickness").asDouble(0);
        // The visible faces: contentFrontSize/contentBackSize sit inside the wrap and the board's
        // edge, and a hardcover has a joint (hinge) between each face and the spine.
        double inset = n.path("contentBackSize").path("left").isNumber()
            ? n.path("contentBackSize").path("left").asDouble() : wrap;
        double hinge = n.path("jointBackSize").path("width").asDouble(0);
        try {
            return new ai.genesisbrands.platform.print.CoverDimensions(whole.path("width").asDouble(),
                whole.path("height").asDouble(), spine.path("width").asDouble(), wrap, hinge, inset);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Print area key to Gelato's file type: the main side is {@code default}; a book's
     * {@code cover} and {@code inside} pass through (Gelato's documented book file types).
     * // VERIFY against API docs
     */
    static String fileType(String area) {
        return area == null || area.equals("front") || area.equals("default") ? "default" : area;
    }

    static String shipmentMethod(String neutral) {
        return switch (neutral) {
            case "express" -> "express";
            default -> "normal"; // VERIFY: Gelato also accepts per-country shipmentMethodUid values
        };
    }

    private static ObjectNode address(ShipTo s) {
        ObjectNode a = JSON.createObjectNode();
        String name = s.name() == null ? "" : s.name().trim();
        int sp = name.lastIndexOf(' ');
        a.put("firstName", sp > 0 ? name.substring(0, sp) : name);
        a.put("lastName", sp > 0 ? name.substring(sp + 1) : "");
        if (s.company() != null) a.put("companyName", s.company());
        a.put("addressLine1", s.line1());
        if (s.line2() != null) a.put("addressLine2", s.line2());
        a.put("city", s.city());
        if (s.region() != null) a.put("state", s.region());
        a.put("postCode", s.postalCode());
        a.put("country", s.country());
        if (s.email() != null) a.put("email", s.email());
        if (s.phone() != null) a.put("phone", s.phone());
        return a;
    }

    static PartnerQuote parseQuote(String json, PartnerOrder order) {
        JsonNode root = read(json);
        JsonNode quote = root.path("quotes").path(0);
        if (quote.isMissingNode()) throw PrintPartnerException.permanent("Gelato returned no quote for this order");
        String currency = order.currency();
        BigDecimal total = BigDecimal.ZERO;
        List<PartnerQuote.LineCost> costs = new ArrayList<>();
        for (JsonNode p : quote.path("products")) {
            // price is read as the unit price. // VERIFY against API docs
            BigDecimal unit = decimal(p.path("price"));
            int qty = p.path("quantity").asInt(1);
            BigDecimal line = unit.multiply(BigDecimal.valueOf(qty));
            costs.add(new PartnerQuote.LineCost(p.path("itemReferenceId").asText(), unit, line));
            total = total.add(line);
            if (p.hasNonNull("currency")) currency = p.get("currency").asText();
        }
        JsonNode method = cheapest(quote.path("shipmentMethods"), order.shippingMethod());
        BigDecimal shipping = method == null ? BigDecimal.ZERO : decimal(method.path("price"));
        Integer min = method != null && method.hasNonNull("minDeliveryDays") ? method.get("minDeliveryDays").asInt() : null;
        Integer max = method != null && method.hasNonNull("maxDeliveryDays") ? method.get("maxDeliveryDays").asInt() : null;
        return new PartnerQuote("gelato", currency, costs, shipping, total.add(shipping), min, max, null);
    }

    private static JsonNode cheapest(JsonNode methods, String neutral) {
        JsonNode best = null;
        for (JsonNode m : methods) {
            String type = m.path("type").asText("").toLowerCase(Locale.ROOT);
            if (neutral != null && neutral.equals("express") != type.equals("express")) continue;
            if (best == null || decimal(m.path("price")).compareTo(decimal(best.path("price"))) < 0) best = m;
        }
        if (best == null && methods.size() > 0) best = methods.get(0);
        return best;
    }

    /** The order JSON ({@code GET /v4/orders/{id}} or one hit of a search) as a neutral status. */
    static PartnerStatus parseOrder(JsonNode order) {
        String ref = order.path("id").asText(order.path("orderId").asText(null));
        PartnerStatus.State state = state(order.path("fulfillmentStatus").asText(""));
        JsonNode item = order.path("items").path(0);
        JsonNode ship = item.path("fulfillments").path(0);
        String tn = text(ship, "trackingCode", text(item, "trackingCode", null));
        String tu = text(ship, "trackingUrl", text(item, "trackingUrl", null));
        String carrier = text(ship, "shipmentMethodName", text(ship, "carrier", null));
        return new PartnerStatus(ref, state, tn, tu, carrier, text(order, "message", null), updated(order));
    }

    /** Webhook payload ({@code order_status_updated} / {@code order_item_tracking_code_updated}). // VERIFY against API docs */
    static PartnerStatus parseWebhook(JsonNode ev) {
        String ref = ev.path("orderId").asText(null);
        if (ref == null) return null;
        String event = ev.path("event").asText("");
        PartnerStatus.State state = event.equals("order_item_tracking_code_updated") && !ev.hasNonNull("fulfillmentStatus")
            ? PartnerStatus.State.SHIPPED : state(ev.path("fulfillmentStatus").asText(""));
        JsonNode item = ev.path("items").path(0);
        return new PartnerStatus(ref, state, text(item, "trackingCode", text(ev, "trackingCode", null)),
            text(item, "trackingUrl", text(ev, "trackingUrl", null)), text(item, "carrier", text(ev, "carrier", null)),
            text(ev, "comment", null), updated(ev));
    }

    /** Gelato fulfilment status to the neutral state. // VERIFY against API docs */
    static PartnerStatus.State state(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "in_production", "printed" -> PartnerStatus.State.IN_PRODUCTION;
            case "shipped" -> PartnerStatus.State.SHIPPED;
            case "delivered" -> PartnerStatus.State.DELIVERED;
            case "canceled", "cancelled" -> PartnerStatus.State.CANCELLED;
            case "failed", "not_connected" -> PartnerStatus.State.FAILED;
            default -> PartnerStatus.State.RECEIVED; // created, passed, pending_approval, draft ...
        };
    }

    static JsonNode read(String json) {
        try {
            return JSON.readTree(json == null ? "" : json);
        } catch (Exception e) {
            throw PrintPartnerException.permanent("Gelato sent a reply that is not JSON");
        }
    }

    private static Instant updated(JsonNode n) {
        for (String f : new String[] {"updatedAt", "createdAt"}) {
            if (n.hasNonNull(f)) {
                try {
                    return Instant.parse(n.get(f).asText());
                } catch (RuntimeException ignored) {
                    // not an ISO instant: leave unknown
                }
            }
        }
        return null;
    }

    private static String text(JsonNode n, String field, String fallback) {
        return n.hasNonNull(field) && !n.get(field).asText().isBlank() ? n.get(field).asText() : fallback;
    }

    private static BigDecimal decimal(JsonNode n) {
        return n.isMissingNode() || n.isNull() ? BigDecimal.ZERO : new BigDecimal(n.asText("0"));
    }
}
