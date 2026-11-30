package ai.genesisbrands.printpartner.cloudprinter;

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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Every Cloudprinter CloudCore field name in one place. Written from the public API as
 * remembered, not from a live read of the docs: every mapping marked VERIFY must be checked
 * against Cloudprinter's API documentation before going live.
 */
final class CloudprinterMapping {

    private static final ObjectMapper JSON = new ObjectMapper();

    private CloudprinterMapping() {}

    /** The reference we use for an order at Cloudprinter: the idempotency key, so it is also the dedupe key. */
    static String reference(PartnerOrder o) {
        return o.idempotencyKey() != null ? o.idempotencyKey() : o.orderId();
    }

    /** {@code POST /orders/add}. // VERIFY against API docs */
    static String addBody(String apiKey, PartnerOrder o) {
        ObjectNode n = JSON.createObjectNode();
        n.put("apikey", apiKey);
        n.put("reference", reference(o));
        if (o.shipTo().email() != null) n.put("email", o.shipTo().email());
        n.putArray("addresses").add(address(o.shipTo()));
        n.set("items", items(o.lines(), true));
        n.put("shipping_level", shippingLevel(o.shippingMethod()));
        return n.toString();
    }

    /** {@code POST /orders/quote}. // VERIFY against API docs */
    static String quoteBody(String apiKey, PartnerOrder o) {
        ObjectNode n = JSON.createObjectNode();
        n.put("apikey", apiKey);
        n.put("country", o.shipTo().country());
        n.put("currency", o.currency());
        n.set("items", items(o.lines(), false));
        return n.toString();
    }

    /** {@code POST /orders/info} and {@code /orders/cancel}. // VERIFY against API docs */
    static String referenceBody(String apiKey, String reference) {
        ObjectNode n = JSON.createObjectNode();
        n.put("apikey", apiKey);
        n.put("reference", reference);
        return n.toString();
    }

    /**
     * {@code POST /products/info}: the product's options. Colour choices are options whose type
     * names a colour; each becomes a variant ordered as the same product plus that option. // VERIFY
     * against a real apparel product: the documented examples are books.
     */
    static java.util.List<ai.genesisbrands.platform.print.PartnerVariant> parseVariants(String sku, JsonNode info) {
        java.util.List<ai.genesisbrands.platform.print.PartnerVariant> out = new java.util.ArrayList<>();
        for (JsonNode o : info.path("options")) {
            String type = o.path("type").asText("").toLowerCase(java.util.Locale.ROOT);
            String ref = o.path("reference").asText("");
            if (ref.isBlank() || !(type.contains("colour") || type.contains("color"))) continue;
            if (type.contains("paper") || type.contains("print")) continue; // print colour modes, not product colours
            out.add(new ai.genesisbrands.platform.print.PartnerVariant(sku, ref, text(o, "note", ref), null, null,
                java.util.Map.of("colour", ref), java.util.List.of()));
        }
        return out;
    }

    static String shippingLevel(String neutral) {
        return "express".equals(neutral) ? "cp_fast" : "cp_saver"; // VERIFY against API docs
    }

    private static ArrayNode items(List<PartnerOrderLine> lines, boolean withFiles) {
        ArrayNode arr = JSON.createArrayNode();
        for (PartnerOrderLine l : lines) {
            ObjectNode i = arr.addObject();
            i.put("reference", l.lineId());
            i.put("product", l.sku());
            i.put("count", l.quantity());
            ArrayNode opts = i.putArray("options");
            // Our options are already Cloudprinter option references; each value is one option. // VERIFY against API docs
            l.options().values().forEach(v -> opts.addObject().put("type", v).put("count", 1));
            if (withFiles) {
                ArrayNode files = i.putArray("files");
                l.printFiles().forEach((area, url) -> files.addObject().put("type", fileType(area)).put("url", url));
            }
        }
        return arr;
    }

    /** Print area key to Cloudprinter file type: {@code product} is the content, {@code cover} the cover. // VERIFY against API docs */
    static String fileType(String area) {
        return "cover".equals(area) ? "cover" : "product";
    }

    private static ObjectNode address(ShipTo s) {
        ObjectNode a = JSON.createObjectNode();
        a.put("type", "delivery");
        String name = s.name() == null ? "" : s.name().trim();
        int sp = name.lastIndexOf(' ');
        a.put("firstname", sp > 0 ? name.substring(0, sp) : name);
        a.put("lastname", sp > 0 ? name.substring(sp + 1) : "");
        if (s.company() != null) a.put("company", s.company());
        a.put("street1", s.line1());
        if (s.line2() != null) a.put("street2", s.line2());
        a.put("zip", s.postalCode());
        a.put("city", s.city());
        if (s.region() != null) a.put("state", s.region());
        a.put("country", s.country());
        if (s.email() != null) a.put("email", s.email());
        if (s.phone() != null) a.put("phone", s.phone());
        return a;
    }

    static PartnerQuote parseQuote(String json, PartnerOrder order) {
        JsonNode root = read(json);
        // Item prices and the cheapest shipping level. // VERIFY against API docs
        BigDecimal items = BigDecimal.ZERO;
        List<PartnerQuote.LineCost> costs = new ArrayList<>();
        JsonNode lineNodes = root.path("items");
        for (int i = 0; i < order.lines().size(); i++) {
            PartnerOrderLine l = order.lines().get(i);
            BigDecimal line = decimal(lineNodes.path(i).path("price"));
            BigDecimal unit = l.quantity() > 0 ? line.divide(BigDecimal.valueOf(l.quantity()), 4, java.math.RoundingMode.HALF_UP) : line;
            costs.add(new PartnerQuote.LineCost(l.lineId(), unit, line));
            items = items.add(line);
        }
        if (lineNodes.isMissingNode() || lineNodes.isEmpty()) items = decimal(root.path("price"));
        String wanted = shippingLevel(order.shippingMethod());
        BigDecimal shipping = BigDecimal.ZERO;
        BigDecimal best = null;
        for (JsonNode lvl : root.path("shipping_levels")) {
            BigDecimal p = decimal(lvl.path("price"));
            boolean match = wanted.equals(lvl.path("shipping_level").asText());
            if (match || best == null) {
                best = p;
                shipping = p;
            }
            if (match) break;
        }
        String currency = root.hasNonNull("currency") ? root.get("currency").asText() : order.currency();
        return new PartnerQuote("cloudprinter", currency, costs, shipping, items.add(shipping), null, null, null);
    }

    /** {@code /orders/info} reply. // VERIFY against API docs */
    static PartnerStatus parseInfo(String reference, JsonNode info) {
        JsonNode ship = info.path("shipments").path(0);
        return new PartnerStatus(reference, state(info.path("state").asText(info.path("status").asText(""))),
            text(ship, "tracking", text(ship, "tracking_number", null)), text(ship, "tracking_url", null),
            text(ship, "carrier", null), text(info, "message", null), null);
    }

    /** Webhook payload: order reference, an event/state and shipment tracking. // VERIFY against API docs */
    static PartnerStatus parseWebhook(JsonNode ev) {
        String ref = text(ev, "order_reference", text(ev, "reference", null));
        if (ref == null) return null;
        String raw = text(ev, "type", text(ev, "state", ""));
        JsonNode ship = ev.has("shipment") ? ev.get("shipment") : ev;
        return new PartnerStatus(ref, state(raw), text(ship, "tracking", text(ship, "tracking_number", null)),
            text(ship, "tracking_url", null), text(ship, "carrier", null), text(ev, "message", null), null);
    }

    /** Cloudprinter state or event to neutral state. // VERIFY against API docs */
    static PartnerStatus.State state(String s) {
        String v = s.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
        if (v.contains("cancel")) return PartnerStatus.State.CANCELLED;
        if (v.contains("error") || v.contains("fail") || v.contains("reject")) return PartnerStatus.State.FAILED;
        if (v.contains("deliver")) return PartnerStatus.State.DELIVERED;
        if (v.contains("ship")) return PartnerStatus.State.SHIPPED;
        if (v.contains("produc") || v.contains("print") || v.contains("progress")) return PartnerStatus.State.IN_PRODUCTION;
        return PartnerStatus.State.RECEIVED;
    }

    static JsonNode read(String json) {
        try {
            return JSON.readTree(json == null ? "" : json);
        } catch (Exception e) {
            throw PrintPartnerException.permanent("Cloudprinter sent a reply that is not JSON");
        }
    }

    private static String text(JsonNode n, String field, String fallback) {
        return n.hasNonNull(field) && !n.get(field).asText().isBlank() ? n.get(field).asText() : fallback;
    }

    private static BigDecimal decimal(JsonNode n) {
        return n.isMissingNode() || n.isNull() ? BigDecimal.ZERO : new BigDecimal(n.asText("0"));
    }
}
