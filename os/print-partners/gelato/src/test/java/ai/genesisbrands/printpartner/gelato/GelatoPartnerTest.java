package ai.genesisbrands.printpartner.gelato;

import ai.genesisbrands.platform.print.PartnerHttp;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartnerException;
import ai.genesisbrands.platform.print.ShipTo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GelatoPartnerTest {

    static final class Script {
        final Deque<PartnerHttp.Response> replies = new ArrayDeque<>();
        final List<PartnerHttp.Request> sent = new ArrayList<>();

        Script reply(int status, String body) {
            replies.add(new PartnerHttp.Response(status, body, Map.of()));
            return this;
        }

        PartnerHttp http() {
            return new PartnerHttp(req -> {
                sent.add(req);
                if (replies.isEmpty()) throw new AssertionError("Unexpected request " + req.method() + " " + req.url());
                return replies.poll();
            });
        }
    }

    private static GelatoProperties props() {
        GelatoProperties p = new GelatoProperties();
        p.setApiKey("key");
        p.setWebhookSecret("s3cret");
        p.setSandbox(false);
        return p;
    }

    private static final PartnerOrder ORDER = new PartnerOrder("order-1", "idem-1",
        List.of(new PartnerOrderLine("line-1", "cards_pf_bx_pt_350-gsm", 250, Map.of(), new java.util.TreeMap<>(Map.of("front", "https://f/1", "back", "https://f/2")).descendingMap())),
        new ShipTo("Ada Lovelace", "Acme", "1 High St", null, "London", null, "N1 1AA", "GB", "ada@example.com", null),
        "GBP", "standard");

    @Test
    void inertWithoutApiKey() {
        GelatoPartner p = new GelatoPartner(new GelatoProperties(), new Script().http());
        assertFalse(p.configured());
        assertFalse(p.supports("sku", "GB"));
        assertThrows(PrintPartnerException.class, () -> p.status("x"));
    }

    @Test
    void submitMapsRequestAndParsesStatus() throws Exception {
        Script s = new Script().reply(200, "{\"orders\":[]}")
            .reply(201, "{\"id\":\"g-1\",\"fulfillmentStatus\":\"created\"}");
        PartnerStatus st = new GelatoPartner(props(), s.http()).submit(ORDER);
        assertEquals("g-1", st.partnerRef());
        assertEquals(PartnerStatus.State.RECEIVED, st.state());
        PartnerHttp.Request create = s.sent.get(1);
        assertEquals("https://order.gelatoapis.com/v4/orders", create.url());
        assertEquals("key", create.headers().get("X-API-KEY"));
        JsonNode body = new ObjectMapper().readTree(create.body());
        assertEquals("order", body.path("orderType").asText());
        assertEquals("idem-1", body.path("orderReferenceId").asText());
        assertEquals("cards_pf_bx_pt_350-gsm", body.path("items").path(0).path("productUid").asText());
        assertEquals(250, body.path("items").path(0).path("quantity").asInt());
        assertEquals("default", body.path("items").path(0).path("files").path(0).path("type").asText());
        assertEquals("Ada", body.path("shippingAddress").path("firstName").asText());
        assertEquals("N1 1AA", body.path("shippingAddress").path("postCode").asText());
    }

    @Test
    void submitIsIdempotentWhenOrderAlreadyExists() {
        Script s = new Script().reply(200, "{\"orders\":[{\"id\":\"g-9\",\"fulfillmentStatus\":\"in_production\"}]}");
        PartnerStatus st = new GelatoPartner(props(), s.http()).submit(ORDER);
        assertEquals("g-9", st.partnerRef());
        assertEquals(PartnerStatus.State.IN_PRODUCTION, st.state());
        assertEquals(1, s.sent.size());
    }

    @Test
    void sandboxSendsDraftOrders() throws Exception {
        GelatoProperties p = props();
        p.setSandbox(true);
        Script s = new Script().reply(200, "{\"orders\":[]}").reply(201, "{\"id\":\"g-2\",\"fulfillmentStatus\":\"draft\"}");
        new GelatoPartner(p, s.http()).submit(ORDER);
        assertEquals("draft", new ObjectMapper().readTree(s.sent.get(1).body()).path("orderType").asText());
    }

    @Test
    void serverErrorsAreRetryableClientErrorsAreNot() {
        assertTrue(assertThrows(PrintPartnerException.class,
            () -> new GelatoPartner(props(), new Script().reply(200, "{\"orders\":[]}").reply(503, "down").http()).submit(ORDER)).retryable());
        assertFalse(assertThrows(PrintPartnerException.class,
            () -> new GelatoPartner(props(), new Script().reply(200, "{\"orders\":[]}").reply(400, "bad sku").http()).submit(ORDER)).retryable());
    }

    @Test
    void quoteParsesCostAndPicksCheapestShipping() {
        String json = "{\"quotes\":[{\"products\":[{\"itemReferenceId\":\"line-1\",\"quantity\":250,\"price\":0.1,\"currency\":\"GBP\"}],"
            + "\"shipmentMethods\":[{\"type\":\"normal\",\"price\":5.5,\"minDeliveryDays\":3,\"maxDeliveryDays\":5},"
            + "{\"type\":\"normal\",\"price\":4.5,\"minDeliveryDays\":4,\"maxDeliveryDays\":7},"
            + "{\"type\":\"express\",\"price\":9,\"minDeliveryDays\":1,\"maxDeliveryDays\":2}]}]}";
        PartnerQuote q = new GelatoPartner(props(), new Script().reply(200, json).http()).quote(ORDER);
        assertEquals(0, q.lines().get(0).lineCost().compareTo(new java.math.BigDecimal("25")));
        assertEquals(0, q.shippingCost().compareTo(new java.math.BigDecimal("4.5")));
        assertEquals(0, q.totalCost().compareTo(new java.math.BigDecimal("29.5")));
        assertEquals(4, q.minDays());
    }

    @Test
    void cancelReturnsFalseWhenTooLate() {
        assertTrue(new GelatoPartner(props(), new Script().reply(200, "{}").http()).cancel("g-1"));
        assertFalse(new GelatoPartner(props(), new Script().reply(409, "in production").http()).cancel("g-1"));
    }

    @Test
    void webhookIsVerifiedAndParsed() {
        GelatoPartner p = new GelatoPartner(props(), new Script().http());
        String body = "{\"event\":\"order_status_updated\",\"orderId\":\"g-1\",\"fulfillmentStatus\":\"shipped\","
            + "\"items\":[{\"trackingCode\":\"TRK1\",\"trackingUrl\":\"https://t/1\",\"carrier\":\"DHL\"}]}";
        PartnerStatus st = p.parseWebhook(Map.of("x-webhook-secret", "s3cret"), body).orElseThrow();
        assertEquals("g-1", st.partnerRef());
        assertEquals(PartnerStatus.State.SHIPPED, st.state());
        assertEquals("TRK1", st.trackingNumber());
        assertEquals("DHL", st.carrier());
        assertThrows(PrintPartnerException.class, () -> p.parseWebhook(Map.of("x-webhook-secret", "wrong"), body));
        assertThrows(PrintPartnerException.class, () -> p.parseWebhook(Map.of(), body));
    }

    @Test
    void variantsFindTheCatalogAndListEveryColourAndSize() {
        String base = "{\"productUid\":\"apparel_gco_white_gsi_m\",\"attributes\":{\"GarmentCategory\":\"t-shirt\",\"GarmentColor\":\"white\",\"GarmentSize\":\"m\"}}";
        String catalogs = "{\"data\":[{\"catalogUid\":\"cards\",\"title\":\"Cards\"},{\"catalogUid\":\"t-shirts\",\"title\":\"T-shirts\"}]}";
        String cards = "{\"productAttributes\":[{\"productAttributeUid\":\"PaperType\",\"values\":[]}]}";
        String shirts = "{\"productAttributes\":["
            + "{\"productAttributeUid\":\"GarmentCategory\",\"values\":[{\"productAttributeValueUid\":\"t-shirt\",\"title\":\"T-shirt\"}]},"
            + "{\"productAttributeUid\":\"GarmentColor\",\"title\":\"Colour\",\"values\":[{\"productAttributeValueUid\":\"white\",\"title\":\"White\"},{\"productAttributeValueUid\":\"heather-navy\",\"title\":\"Heather Navy\"}]},"
            + "{\"productAttributeUid\":\"GarmentSize\",\"values\":[{\"productAttributeValueUid\":\"m\",\"title\":\"M\"}]}]}";
        String found = "{\"products\":["
            + "{\"productUid\":\"apparel_gco_white_gsi_m\",\"attributes\":{\"GarmentCategory\":\"t-shirt\",\"GarmentColor\":\"white\",\"GarmentSize\":\"m\"},\"supportedCountries\":[\"GB\",\"US\"]},"
            + "{\"productUid\":\"apparel_gco_heather-navy_gsi_m\",\"attributes\":{\"GarmentCategory\":\"t-shirt\",\"GarmentColor\":\"heather-navy\",\"GarmentSize\":\"m\"},\"supportedCountries\":[\"GB\"]},"
            + "{\"productUid\":\"apparel_gco_white_gsi_m\",\"attributes\":{\"GarmentColor\":\"white\"}}]}";
        Script s = new Script().reply(200, base).reply(200, catalogs).reply(200, cards).reply(200, shirts).reply(200, found);
        var variants = new GelatoPartner(props(), s.http()).variants("apparel_gco_white_gsi_m", null);

        assertEquals(2, variants.size());
        var navy = variants.get(1);
        assertEquals("apparel_gco_heather-navy_gsi_m", navy.sku());
        assertEquals("heather-navy", navy.colourKey());
        assertEquals("Heather Navy", navy.colourLabel());
        assertEquals("M", navy.sizeLabel());
        assertEquals(List.of("GB"), navy.countries());
        PartnerHttp.Request search = s.sent.get(4);
        assertTrue(search.url().endsWith("/v3/catalogs/t-shirts/products:search"));
        assertTrue(search.body().contains("GarmentCategory"));
        assertFalse(search.body().contains("GarmentColor"));
        assertFalse(search.body().contains("GarmentSize"));
        assertTrue(s.sent.get(0).url().startsWith("https://product.gelatoapis.com/v3/products/"));
    }

    @Test
    void anUnknownCatalogIsAPermanentError() {
        String base = "{\"attributes\":{\"Foo\":\"bar\"}}";
        Script s = new Script().reply(200, base).reply(200, "[]");
        assertFalse(assertThrows(PrintPartnerException.class,
            () -> new GelatoPartner(props(), s.http()).variants("x", null)).retryable());
    }
}
