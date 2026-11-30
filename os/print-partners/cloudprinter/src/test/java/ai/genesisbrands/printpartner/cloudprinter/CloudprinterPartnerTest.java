package ai.genesisbrands.printpartner.cloudprinter;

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

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CloudprinterPartnerTest {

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

    private static CloudprinterProperties props() {
        CloudprinterProperties p = new CloudprinterProperties();
        p.setApiKey("key");
        p.setWebhookSecret("s3cret");
        p.setSandbox(false);
        return p;
    }

    private static final PartnerOrder ORDER = new PartnerOrder("order-1", "idem-1",
        List.of(new PartnerOrderLine("line-1", "card_85x55", 100, Map.of("paper", "paper_350gsm"), Map.of("front", "https://f/1"))),
        new ShipTo("Ada Lovelace", null, "1 High St", null, "London", null, "N1 1AA", "GB", "ada@example.com", "123"),
        "EUR", "express");

    @Test
    void inertWithoutApiKey() {
        CloudprinterPartner p = new CloudprinterPartner(new CloudprinterProperties(), new Script().http());
        assertFalse(p.configured());
        assertFalse(p.supports("sku", "GB"));
        assertThrows(PrintPartnerException.class, () -> p.status("x"));
    }

    @Test
    void sandboxNeverSendsTheOrder() {
        CloudprinterProperties props = props();
        props.setSandbox(true);
        Script s = new Script(); // any request fails the test
        CloudprinterPartner p = new CloudprinterPartner(props, s.http());
        PartnerStatus st = p.submit(ORDER);
        assertEquals("sandbox:idem-1", st.partnerRef());
        assertEquals(PartnerStatus.State.RECEIVED, p.status(st.partnerRef()).state());
        assertTrue(p.cancel(st.partnerRef()));
        assertTrue(s.sent.isEmpty());
    }

    @Test
    void submitMapsRequest() throws Exception {
        Script s = new Script().reply(404, "{\"error\":\"not found\"}").reply(200, "{\"order\":\"cp-1\"}");
        PartnerStatus st = new CloudprinterPartner(props(), s.http()).submit(ORDER);
        assertEquals("idem-1", st.partnerRef());
        assertEquals(PartnerStatus.State.RECEIVED, st.state());
        PartnerHttp.Request add = s.sent.get(1);
        assertEquals("https://api.cloudprinter.com/cloudcore/1.0/orders/add", add.url());
        JsonNode b = new ObjectMapper().readTree(add.body());
        assertEquals("key", b.path("apikey").asText());
        assertEquals("idem-1", b.path("reference").asText());
        assertEquals("cp_fast", b.path("shipping_level").asText());
        assertEquals("delivery", b.path("addresses").path(0).path("type").asText());
        assertEquals("N1 1AA", b.path("addresses").path(0).path("zip").asText());
        assertEquals("card_85x55", b.path("items").path(0).path("product").asText());
        assertEquals(100, b.path("items").path(0).path("count").asInt());
        assertEquals("paper_350gsm", b.path("items").path(0).path("options").path(0).path("type").asText());
        assertEquals("product", b.path("items").path(0).path("files").path(0).path("type").asText());
    }

    @Test
    void submitIsIdempotentWhenReferenceExists() {
        Script s = new Script().reply(200, "{\"reference\":\"idem-1\",\"state\":\"in_production\"}");
        PartnerStatus st = new CloudprinterPartner(props(), s.http()).submit(ORDER);
        assertEquals(PartnerStatus.State.IN_PRODUCTION, st.state());
        assertEquals(1, s.sent.size());
    }

    @Test
    void retryableMapping() {
        assertTrue(assertThrows(PrintPartnerException.class, () -> new CloudprinterPartner(props(),
            new Script().reply(404, "{}").reply(429, "slow down").http()).submit(ORDER)).retryable());
        assertFalse(assertThrows(PrintPartnerException.class, () -> new CloudprinterPartner(props(),
            new Script().reply(404, "{}").reply(400, "bad product").http()).submit(ORDER)).retryable());
    }

    @Test
    void quoteUsesMatchingShippingLevel() {
        String json = "{\"items\":[{\"price\":\"20.00\"}],\"shipping_levels\":["
            + "{\"shipping_level\":\"cp_saver\",\"price\":\"3.00\"},{\"shipping_level\":\"cp_fast\",\"price\":\"8.00\"}]}";
        PartnerQuote q = new CloudprinterPartner(props(), new Script().reply(200, json).http()).quote(ORDER);
        assertEquals(0, q.shippingCost().compareTo(new BigDecimal("8")));
        assertEquals(0, q.totalCost().compareTo(new BigDecimal("28")));
        assertEquals(0, q.lines().get(0).unitCost().compareTo(new BigDecimal("0.2")));
    }

    @Test
    void statusParsesTracking() {
        String json = "{\"state\":\"shipped\",\"shipments\":[{\"tracking\":\"T1\",\"tracking_url\":\"https://t\",\"carrier\":\"UPS\"}]}";
        PartnerStatus st = new CloudprinterPartner(props(), new Script().reply(200, json).http()).status("idem-1");
        assertEquals(PartnerStatus.State.SHIPPED, st.state());
        assertEquals("T1", st.trackingNumber());
        assertEquals("UPS", st.carrier());
    }

    @Test
    void webhookIsVerifiedAndParsed() {
        CloudprinterPartner p = new CloudprinterPartner(props(), new Script().http());
        String body = "{\"apikey\":\"s3cret\",\"order_reference\":\"idem-1\",\"type\":\"ItemShipped\",\"tracking\":\"T9\"}";
        PartnerStatus st = p.parseWebhook(Map.of(), body).orElseThrow();
        assertEquals("idem-1", st.partnerRef());
        assertEquals(PartnerStatus.State.SHIPPED, st.state());
        assertEquals("T9", st.trackingNumber());
        assertThrows(PrintPartnerException.class, () -> p.parseWebhook(Map.of(), body.replace("s3cret", "nope")));
    }

    @Test
    void productColourOptionsBecomeVariants() throws Exception {
        JsonNode info = new ObjectMapper().readTree("{\"options\":["
            + "{\"reference\":\"tshirt_color_black\",\"note\":\"Black\",\"type\":\"tshirt_color\"},"
            + "{\"reference\":\"print_color_4_0\",\"note\":\"4/0\",\"type\":\"print_color\"},"
            + "{\"reference\":\"paper_150mcg\",\"note\":\"150gsm\",\"type\":\"paper\"}]}");
        var v = CloudprinterMapping.parseVariants("tshirt_basic", info);
        assertEquals(1, v.size());
        assertEquals("tshirt_basic", v.get(0).sku());
        assertEquals("Black", v.get(0).colourLabel());
        assertEquals(Map.of("colour", "tshirt_color_black"), v.get(0).options());
    }
}
