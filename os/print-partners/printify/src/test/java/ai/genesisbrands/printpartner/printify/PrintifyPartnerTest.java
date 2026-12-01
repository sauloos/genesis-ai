package ai.genesisbrands.printpartner.printify;

import ai.genesisbrands.platform.print.PartnerHttp;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerOrderLine;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PartnerVariant;
import ai.genesisbrands.platform.print.PrintPartnerException;
import ai.genesisbrands.platform.print.ShipTo;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PrintifyPartnerTest {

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

    private static PrintifyProperties props(boolean sandbox) {
        PrintifyProperties p = new PrintifyProperties();
        p.setApiKey("tok");
        p.setShopId("77");
        p.setSandbox(sandbox);
        return p;
    }

    private static PrintifyPartner partner(Script s, boolean sandbox) {
        return new PrintifyPartner(props(sandbox), s.http(), Clock.systemUTC());
    }

    private static final Map<String, String> FILES = new LinkedHashMap<>(Map.of("front", "https://f/front.png"));
    private static final PartnerOrder ORDER = new PartnerOrder("order-1", "idem-1",
        List.of(new PartnerOrderLine("line-1", "1446/99/105362/front", 2, Map.of(), FILES)),
        new ShipTo("Ada King Lovelace", null, "1 Main St", null, "Austin", "TX", "73301", "US", "ada@example.com", null),
        "USD", "standard");

    @Test
    void parsesSkus() {
        assertEquals(new PrintifySku(1446, 99L, null, "front"), PrintifySku.parse("1446/99/front"));
        assertEquals(new PrintifySku(1446, 99L, 105362L, "front"), PrintifySku.parse("1446/99/105362/front"));
        assertEquals(new PrintifySku(1446, null, null, null), PrintifySku.parse("1446"));
        assertNull(PrintifySku.parse("cap"));
        assertTrue(PrintifySku.parse("1446/99/105362/front").orderable());
        assertFalse(PrintifySku.parse("1446/99/front").orderable());
    }

    @Test
    void inertWithoutToken() {
        PrintifyPartner p = new PrintifyPartner(new PrintifyProperties(), new Script().http(), Clock.systemUTC());
        assertFalse(p.configured());
        assertFalse(p.supports("1446/99/front", "US"));
        assertTrue(p.sandbox());
    }

    @Test
    void listsColoursThatHaveThePosition() {
        Script s = new Script()
            .reply(200, """
                {"variants":[
                  {"id":1,"options":{"color":"Navy / White","size":"One size"},"placeholders":[{"position":"front","decoration_method":"embroidery"}]},
                  {"id":2,"options":{"color":"Black","size":"One size"},"placeholders":[{"position":"front_dtf","decoration_method":"dtf"}]}]}""")
            .reply(200, """
                {"profiles":[{"variant_ids":[1],"countries":["US","CA"]},{"variant_ids":[1],"countries":["GB"]}]}""");
        List<PartnerVariant> v = partner(s, true).variants("1446/99/front", null);
        assertEquals(1, v.size());
        assertEquals("1446/99/1/front", v.get(0).sku());
        assertEquals("navy-white", v.get(0).colourKey());
        assertEquals("Navy / White", v.get(0).colourLabel());
        assertEquals(List.of("US", "CA", "GB"), v.get(0).countries());
        assertTrue(s.sent.get(0).url().endsWith("/catalog/blueprints/1446/print_providers/99/variants.json?show-out-of-stock=0"));
        assertEquals("Bearer tok", s.sent.get(0).headers().get("Authorization"));
        assertNotNull(s.sent.get(0).headers().get("User-Agent"));
    }

    @Test
    void restOfTheWorldMeansNoCountryLimit() {
        Script s = new Script()
            .reply(200, "{\"variants\":[{\"id\":1,\"options\":{\"color\":\"Black\"},\"placeholders\":[{\"position\":\"front\"}]}]}")
            .reply(200, "{\"profiles\":[{\"variant_ids\":[1],\"countries\":[\"US\",\"REST_OF_THE_WORLD\"]}]}");
        assertEquals(List.of(), partner(s, true).variants("1446/99/front", null).get(0).countries());
    }

    @Test
    void wrongPositionNamesTheChoices() {
        Script s = new Script()
            .reply(200, "{\"variants\":[{\"id\":1,\"options\":{\"color\":\"Black\"},\"placeholders\":[{\"position\":\"front_dtf\",\"decoration_method\":\"dtf\"}]}]}")
            .reply(200, "{}");
        PrintPartnerException e = assertThrows(PrintPartnerException.class, () -> partner(s, true).variants("1446/99/front", null));
        assertTrue(e.getMessage().contains("front_dtf (dtf)"), e.getMessage());
    }

    @Test
    void missingProviderListsProviders() {
        Script s = new Script().reply(200, "[{\"id\":99,\"title\":\"Printify Choice\",\"decoration_methods\":[\"embroidery\"]}]");
        PrintPartnerException e = assertThrows(PrintPartnerException.class, () -> partner(s, true).variants("1446", null));
        assertTrue(e.getMessage().contains("1446/99 Printify Choice"), e.getMessage());
    }

    @Test
    void quotesFromShopProductCostAndLiveShipping() throws Exception {
        Script s = new Script()
            .reply(200, "{\"last_page\":1,\"data\":[{\"blueprint_id\":1446,\"print_provider_id\":99,\"variants\":[{\"id\":105362,\"cost\":1350}]}]}")
            .reply(200, "{\"standard\":799,\"priority\":1599}");
        PartnerQuote q = partner(s, true).quote(ORDER);
        assertEquals("USD", q.currency());
        assertEquals(new BigDecimal("13.50"), q.lines().get(0).unitCost());
        assertEquals(new BigDecimal("27.00"), q.lines().get(0).lineCost());
        assertEquals(new BigDecimal("7.99"), q.shippingCost());
        assertEquals(new BigDecimal("34.99"), q.totalCost());
        var body = new ObjectMapper().readTree(s.sent.get(1).body());
        assertEquals(105362, body.path("line_items").get(0).path("variant_id").asInt());
        assertEquals("Ada King", body.path("address_to").path("first_name").asText());
        assertEquals("Lovelace", body.path("address_to").path("last_name").asText());
    }

    @Test
    void quoteWithoutAShopProductFailsSoPricingUsesTheEstimate() {
        Script s = new Script().reply(200, "{\"last_page\":1,\"data\":[]}");
        PrintPartnerException e = assertThrows(PrintPartnerException.class, () -> partner(s, true).quote(ORDER));
        assertFalse(e.retryable());
    }

    @Test
    void sandboxNeverCreatesAnOrder() {
        Script s = new Script();
        PartnerStatus st = partner(s, true).submit(ORDER);
        assertEquals("sandbox:idem-1", st.partnerRef());
        assertTrue(s.sent.isEmpty());
        assertTrue(partner(s, true).cancel(st.partnerRef()));
        assertEquals(PartnerStatus.State.RECEIVED, partner(s, true).status(st.partnerRef()).state());
    }

    @Test
    void submitRefusesAnOrderWithoutAColour() {
        PartnerOrder o = new PartnerOrder("o", "k", List.of(new PartnerOrderLine("l", "1446/99/front", 1, Map.of(), FILES)),
            ORDER.shipTo(), "USD", "standard");
        assertThrows(PrintPartnerException.class, () -> partner(new Script(), true).submit(o));
    }

    @Test
    void liveSubmitCreatesThenSendsToProduction() throws Exception {
        Script s = new Script()
            .reply(200, "{\"id\":\"pf-9\"}")
            .reply(200, "{\"id\":\"pf-9\",\"status\":\"on-hold\"}")
            .reply(200, "{}");
        PartnerStatus st = partner(s, false).submit(ORDER);
        assertEquals("pf-9", st.partnerRef());
        assertEquals(PartnerStatus.State.IN_PRODUCTION, st.state());
        assertTrue(s.sent.get(0).url().endsWith("/shops/77/orders.json"));
        var body = new ObjectMapper().readTree(s.sent.get(0).body());
        assertEquals("idem-1", body.path("external_id").asText());
        assertEquals(1, body.path("shipping_method").asInt());
        var area = body.path("line_items").get(0).path("print_areas").path("front").get(0);
        assertEquals("https://f/front.png", area.path("src").asText());
        assertEquals(1, area.path("scale").asInt());
        assertTrue(s.sent.get(2).url().endsWith("/orders/pf-9/send_to_production.json"));
    }

    @Test
    void retryFindsTheOrderAlreadyCreated() {
        Script s = new Script()
            .reply(400, "{\"error\":\"duplicate external_id\"}")
            .reply(200, "{\"last_page\":1,\"data\":[{\"id\":\"pf-9\",\"external_id\":\"idem-1\"}]}")
            .reply(200, "{\"id\":\"pf-9\",\"status\":\"in-production\"}");
        PartnerStatus st = partner(s, false).submit(ORDER);
        assertEquals("pf-9", st.partnerRef());
        assertEquals(PartnerStatus.State.IN_PRODUCTION, st.state());
        assertEquals(3, s.sent.size());
    }

    @Test
    void readsShipments() {
        Script s = new Script().reply(200, "{\"id\":\"pf-9\",\"status\":\"fulfilled\",\"shipments\":[{\"carrier\":\"usps\",\"number\":\"94001\",\"url\":\"https://t/94001\"}]}");
        PartnerStatus st = partner(s, false).status("pf-9");
        assertEquals(PartnerStatus.State.SHIPPED, st.state());
        assertEquals("94001", st.trackingNumber());
        assertEquals("usps", st.carrier());
    }

    @Test
    void mapsStates() {
        assertEquals(PartnerStatus.State.RECEIVED, PrintifyMapping.state("pending"));
        assertEquals(PartnerStatus.State.RECEIVED, PrintifyMapping.state("on-hold"));
        assertEquals(PartnerStatus.State.IN_PRODUCTION, PrintifyMapping.state("sending-to-production"));
        assertEquals(PartnerStatus.State.CANCELLED, PrintifyMapping.state("canceled"));
        assertEquals(PartnerStatus.State.FAILED, PrintifyMapping.state("unfulfillable"));
    }

    @Test
    void lateCancelReturnsFalse() {
        Script s = new Script().reply(400, "{\"error\":\"in production\"}");
        assertFalse(partner(s, false).cancel("pf-9"));
    }

    @Test
    void findsTheOnlyShop() {
        PrintifyProperties p = props(true);
        p.setShopId("");
        Script s = new Script()
            .reply(200, "[{\"id\":29,\"title\":\"My store\"}]")
            .reply(200, "{\"id\":\"pf-1\",\"status\":\"pending\"}");
        new PrintifyPartner(p, s.http(), Clock.systemUTC()).status("pf-1");
        assertTrue(s.sent.get(1).url().endsWith("/shops/29/orders/pf-1.json"));
    }
}
