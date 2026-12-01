package ai.genesisbrands.printpartner.printify;

import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PartnerVariant;
import ai.genesisbrands.platform.print.PrintPartnerException;
import ai.genesisbrands.platform.print.ShipTo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Every Printify field name in one place, written from the Printify REST API v1 reference
 * (developers.printify.com) and checked against live catalogue reads on 2026-11-30.
 */
final class PrintifyMapping {

    private static final ObjectMapper JSON = new ObjectMapper();

    private PrintifyMapping() {}

    static JsonNode read(String body) {
        try {
            return body == null || body.isBlank() ? JSON.createObjectNode() : JSON.readTree(body);
        } catch (Exception e) {
            throw PrintPartnerException.permanent("Printify sent a reply that is not JSON");
        }
    }

    /**
     * {@code POST /shops/{shop}/orders.json}, an order made on the fly from blueprint, provider and
     * variant. {@code external_id} carries our idempotency key: Printify refuses a second order with it.
     */
    static String orderBody(PartnerOrder o) {
        ObjectNode n = JSON.createObjectNode();
        n.put("external_id", externalId(o));
        n.put("label", o.orderId());
        n.set("line_items", lineItems(o.lines(), true));
        n.put("shipping_method", shippingMethod(o.shippingMethod()));
        n.put("send_shipping_notification", false);
        n.set("address_to", address(o.shipTo()));
        return n.toString();
    }

    /** {@code POST /shops/{shop}/orders/shipping.json}: shipping cost for these items and address. */
    static String shippingBody(PartnerOrder o) {
        ObjectNode n = JSON.createObjectNode();
        n.set("line_items", lineItems(o.lines(), false));
        n.set("address_to", address(o.shipTo()));
        return n.toString();
    }

    static String externalId(PartnerOrder o) {
        return o.idempotencyKey() != null ? o.idempotencyKey() : o.orderId();
    }

    /** Printify's shipping_method: 1 standard, 2 priority, 3 Printify Express, 4 economy. */
    static int shippingMethod(String neutral) {
        return "express".equals(neutral) ? 2 : 1;
    }

    /** The shipping reply's field for our method, in cents. */
    static String shippingField(String neutral) {
        return "express".equals(neutral) ? "priority" : "standard";
    }

    private static ArrayNode lineItems(List<PartnerOrderLine> lines, boolean withFiles) {
        ArrayNode arr = JSON.createArrayNode();
        for (PartnerOrderLine l : lines) {
            PrintifySku sku = orderable(l.sku());
            ObjectNode i = arr.addObject();
            i.put("blueprint_id", sku.blueprint());
            i.put("print_provider_id", sku.provider());
            i.put("variant_id", sku.variant());
            i.put("quantity", l.quantity());
            if (withFiles) i.set("print_areas", printAreas(sku, l.printFiles()));
        }
        return arr;
    }

    /**
     * The first print file goes on the SKU's position (where the mockup shows it). Further files go
     * on the position of the same name, when the template's area key is a Printify position.
     * Each file is centred and fills the placeholder's width (scale 1), as the mockup does.
     */
    static ObjectNode printAreas(PrintifySku sku, Map<String, String> files) {
        ObjectNode areas = JSON.createObjectNode();
        boolean first = true;
        for (Map.Entry<String, String> f : files.entrySet()) {
            String position = first ? sku.position() : f.getKey();
            first = false;
            if (position == null || f.getValue() == null || areas.has(position)) continue;
            ArrayNode images = areas.putArray(position);
            images.addObject().put("src", f.getValue()).put("x", 0.5).put("y", 0.5).put("scale", 1).put("angle", 0);
        }
        if (areas.isEmpty()) throw PrintPartnerException.permanent("Printify needs a print file for " + sku.position());
        return areas;
    }

    static PrintifySku orderable(String sku) {
        PrintifySku s = PrintifySku.parse(sku);
        if (s == null || !s.orderable()) {
            throw PrintPartnerException.permanent("Printify SKU " + sku + " names no colour; use \"Colours from partners\" on the template first");
        }
        return s;
    }

    private static ObjectNode address(ShipTo s) {
        ObjectNode a = JSON.createObjectNode();
        String name = s.name() == null ? "" : s.name().trim();
        int cut = name.lastIndexOf(' ');
        a.put("first_name", cut > 0 ? name.substring(0, cut) : name);
        a.put("last_name", cut > 0 ? name.substring(cut + 1) : "");
        if (s.email() != null) a.put("email", s.email());
        if (s.phone() != null) a.put("phone", s.phone());
        a.put("country", s.country());
        a.put("region", s.region() == null ? "" : s.region());
        a.put("address1", s.line1());
        if (s.line2() != null) a.put("address2", s.line2());
        a.put("city", s.city());
        a.put("zip", s.postalCode());
        if (s.company() != null) a.put("company", s.company());
        return a;
    }

    static BigDecimal cents(long cents) {
        return BigDecimal.valueOf(cents).divide(BigDecimal.valueOf(100), 2, RoundingMode.UNNECESSARY);
    }

    /**
     * Variant costs (cents) from the shop's own products, keyed {@code blueprint/provider/variant}.
     * Printify's catalogue has no prices; a product in the shop carries each variant's cost.
     */
    static void readCosts(JsonNode page, Map<String, Long> into) {
        for (JsonNode p : page.path("data")) {
            String prefix = p.path("blueprint_id").asText() + "/" + p.path("print_provider_id").asText() + "/";
            for (JsonNode v : p.path("variants")) {
                if (v.hasNonNull("cost")) into.putIfAbsent(prefix + v.path("id").asText(), v.path("cost").asLong());
            }
        }
    }

    /** {@code GET /shops/{shop}/orders/{id}.json} to our status. */
    static PartnerStatus parseOrder(String ref, JsonNode o) {
        String raw = o.path("status").asText("");
        PartnerStatus.State state = state(raw);
        JsonNode ship = o.path("shipments").path(0);
        String message = state == PartnerStatus.State.FAILED || state == PartnerStatus.State.CANCELLED ? "Printify: " + raw : null;
        return new PartnerStatus(ref, state, text(ship, "number"), text(ship, "url"), text(ship, "carrier"), message, Instant.now());
    }

    static PartnerStatus.State state(String status) {
        return switch (status == null ? "" : status.toLowerCase(Locale.ROOT)) {
            case "sending-to-production", "in-production" -> PartnerStatus.State.IN_PRODUCTION;
            case "fulfilled", "partially-fulfilled", "shipping" -> PartnerStatus.State.SHIPPED;
            case "delivered" -> PartnerStatus.State.DELIVERED;
            case "canceled", "cancelled" -> PartnerStatus.State.CANCELLED;
            case "has-issues", "unfulfillable" -> PartnerStatus.State.FAILED;
            default -> PartnerStatus.State.RECEIVED; // pending, on-hold, payment-not-received, cost-calculation
        };
    }

    /**
     * The colours of one blueprint at one provider that have the SKU's position, as variant SKUs.
     * Countries come from the provider's shipping profiles; empty when it ships to the rest of the world.
     */
    static List<PartnerVariant> parseVariants(PrintifySku sku, JsonNode variants, JsonNode shipping) {
        Map<Long, List<String>> countries = countries(shipping);
        List<PartnerVariant> out = new ArrayList<>();
        Set<String> positions = new LinkedHashSet<>();
        for (JsonNode v : variants.path("variants")) {
            boolean has = false;
            for (JsonNode ph : v.path("placeholders")) {
                String pos = ph.path("position").asText();
                positions.add(pos + " (" + ph.path("decoration_method").asText("print") + ")");
                if (pos.equals(sku.position())) has = true;
            }
            if (!has) continue;
            String colour = v.path("options").path("color").asText(null);
            String size = v.path("options").path("size").asText(null);
            long id = v.path("id").asLong();
            out.add(new PartnerVariant(sku.variantSku(id), key(colour), colour, key(size), size, Map.of(),
                countries.getOrDefault(id, List.of())));
        }
        if (out.isEmpty()) {
            throw PrintPartnerException.permanent("This product has no print position \"" + sku.position()
                + "\". Use one of: " + String.join(", ", positions) + ", e.g. " + sku.blueprint() + "/" + sku.provider() + "/front");
        }
        return out;
    }

    private static Map<Long, List<String>> countries(JsonNode shipping) {
        Map<Long, Set<String>> m = new HashMap<>();
        Set<Long> everywhere = new java.util.HashSet<>();
        for (JsonNode profile : shipping.path("profiles")) {
            List<String> cs = new ArrayList<>();
            boolean rest = false;
            for (JsonNode c : profile.path("countries")) {
                String code = c.asText();
                if ("REST_OF_THE_WORLD".equals(code)) rest = true;
                else if (code.length() == 2) cs.add(code);
            }
            for (JsonNode id : profile.path("variant_ids")) {
                if (rest) everywhere.add(id.asLong());
                else m.computeIfAbsent(id.asLong(), k -> new LinkedHashSet<>()).addAll(cs);
            }
        }
        Map<Long, List<String>> out = new HashMap<>();
        m.forEach((id, cs) -> { if (!everywhere.contains(id)) out.put(id, List.copyOf(cs)); });
        return out;
    }

    /** "Navy / White" -> "navy-white". */
    static String key(String label) {
        if (label == null || label.isBlank()) return null;
        String k = label.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return k.isEmpty() ? null : k;
    }

    /** "1446/99/front" without a provider: the providers that make the blueprint, for the admin's error. */
    static String providerChoices(long blueprint, JsonNode providers) {
        List<String> out = new ArrayList<>();
        for (JsonNode p : providers) {
            out.add(blueprint + "/" + p.path("id").asText() + " " + p.path("title").asText()
                + " " + p.path("decoration_methods").toString());
        }
        return String.join("; ", out);
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isMissingNode() || v.isNull() || v.asText().isBlank() ? null : v.asText();
    }
}
