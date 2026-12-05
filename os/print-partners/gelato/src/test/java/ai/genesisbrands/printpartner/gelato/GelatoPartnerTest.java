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

    private static final String TOTE_BASE = "{\"productUid\":\"bag_product_bsc_tote-bag_bqa_clc_bsi_std-t_bco_natural_bpr_4-0\",\"attributes\":{"
        + "\"BagColor\":\"natural\",\"BagSize\":\"std-t\",\"BagPrint\":\"4-0\",\"State\":\"published\",\"Legacy\":\"x\"}}";
    private static final String TOTE_CATALOG = "{\"productAttributes\":["
        + "{\"productAttributeUid\":\"BagColor\",\"values\":[{\"productAttributeValueUid\":\"natural\",\"title\":\"Natural\"},{\"productAttributeValueUid\":\"black\",\"title\":\"Black\"}]},"
        + "{\"productAttributeUid\":\"BagSize\",\"values\":[{\"productAttributeValueUid\":\"std-t\",\"title\":\"Standard sized tote bag\"}]},"
        + "{\"productAttributeUid\":\"BagPrint\",\"values\":[{\"productAttributeValueUid\":\"4-0\",\"title\":\"Print on the front\"}]},"
        + "{\"productAttributeUid\":\"State\",\"values\":[{\"productAttributeValueUid\":\"published\",\"title\":\"Published\"}]}]}";
    private static final String TOTE_FOUND = "{\"products\":["
        + "{\"productUid\":\"tote_natural\",\"attributes\":{\"BagColor\":\"natural\",\"BagSize\":\"std-t\"}},"
        + "{\"productUid\":\"tote_black\",\"attributes\":{\"BagColor\":\"black\",\"BagSize\":\"std-t\"}}]}";

    @Test
    void anExplicitCatalogueIsReadDirectlyAndOnlyItsOwnAttributesFilter() {
        Script s = new Script().reply(200, TOTE_BASE).reply(200, TOTE_CATALOG).reply(200, TOTE_FOUND);
        var variants = new GelatoPartner(props(), s.http()).variants("bag_product_bsc_tote-bag_bqa_clc_bsi_std-t_bco_natural_bpr_4-0", "tote-bags");

        assertEquals(3, s.sent.size()); // product, the catalogue, the search: no scan of every catalogue
        assertTrue(s.sent.get(1).url().endsWith("/v3/catalogs/tote-bags"));
        PartnerHttp.Request search = s.sent.get(2);
        assertTrue(search.url().endsWith("/v3/catalogs/tote-bags/products:search"));
        assertTrue(search.body().contains("BagPrint"));
        assertFalse(search.body().contains("Legacy")); // the catalogue does not define it
        assertEquals(List.of("natural", "black"), variants.stream().map(v -> v.colourKey()).toList());
        assertEquals("std-t", variants.get(0).sizeKey());
        assertEquals("Standard sized tote bag", variants.get(0).sizeLabel());
    }

    @Test
    void anUnknownExplicitCatalogueIsAPermanentError() {
        Script s = new Script().reply(200, TOTE_BASE).reply(200, "{\"productAttributes\":[]}");
        assertFalse(assertThrows(PrintPartnerException.class,
            () -> new GelatoPartner(props(), s.http()).variants("x", "nope")).retryable());
    }

    @Test
    void theSearchTriesTheCatalogueNamedLikeTheProductFirstAndSkipsOnesItCannotRead() {
        String catalogs = "{\"data\":[{\"catalogUid\":\"cards\",\"title\":\"Cards\"},{\"catalogUid\":\"tote-bags\",\"title\":\"Tote Bags\"}]}";
        Script s = new Script().reply(200, TOTE_BASE).reply(200, catalogs).reply(200, TOTE_CATALOG).reply(200, TOTE_FOUND);
        // "Legacy" is not in the catalogue, so it does not hold; the search then reports no catalogue.
        assertThrows(PrintPartnerException.class,
            () -> new GelatoPartner(props(), s.http()).variants("bag_product_bsc_tote-bag_x", null));
        assertTrue(s.sent.get(2).url().endsWith("/v3/catalogs/tote-bags")); // read before "cards"

        String base = TOTE_BASE.replace(",\"Legacy\":\"x\"", "");
        Script t = new Script().reply(200, base).reply(200, catalogs).reply(500, "boom").reply(200, TOTE_CATALOG).reply(200, TOTE_FOUND);
        // tote-bags first (500 here), then cards would be next; script it so the first read fails and the second holds.
        var variants = new GelatoPartner(props(), t.http()).variants("bag_product_bsc_tote-bag_x", null);
        assertEquals(2, variants.size());
        assertTrue(t.sent.get(3).url().endsWith("/v3/catalogs/cards"));
    }

    @Test
    void likelyFirstOrdersByWordsSharedWithTheProductUid() {
        var all = List.of(new ai.genesisbrands.platform.print.PartnerCatalogue("cards", "Cards"),
            new ai.genesisbrands.platform.print.PartnerCatalogue("hoodies", "Hoodies"),
            new ai.genesisbrands.platform.print.PartnerCatalogue("tote-bags", "Tote Bags"));
        assertEquals("tote-bags", GelatoCatalogue.likelyFirst(all, "bag_product_bsc_tote-bag_x").get(0).id());
        assertEquals(List.of("cards", "hoodies", "tote-bags"),
            GelatoCatalogue.likelyFirst(all, "zzz").stream().map(c -> c.id()).toList());
    }

    @Test
    void aBookSendsItsCoverAndInsideFilesAndItsPageCount() throws Exception {
        java.util.LinkedHashMap<String, String> files = new java.util.LinkedHashMap<>();
        files.put("cover", "https://f/cover.pdf");
        files.put("inside", "https://f/inside.pdf");
        PartnerOrder book = new PartnerOrder("order-2", "idem-2",
            List.of(new PartnerOrderLine("line-1", "photobooks-hardcover_pf_210x280-mm", 1, Map.of(), files, 28)),
            ORDER.shipTo(), "GBP", null);
        Script s = new Script().reply(200, "{\"orders\":[]}").reply(201, "{\"id\":\"g-3\",\"fulfillmentStatus\":\"created\"}");
        new GelatoPartner(props(), s.http()).submit(book);
        JsonNode item = new ObjectMapper().readTree(s.sent.get(1).body()).path("items").path(0);
        assertEquals(28, item.path("pageCount").asInt());
        assertEquals("cover", item.path("files").path(0).path("type").asText());
        assertEquals("inside", item.path("files").path(1).path("type").asText());
        // A single-page product sends no page count.
        Script t = new Script().reply(200, "{\"orders\":[]}").reply(201, "{\"id\":\"g-4\",\"fulfillmentStatus\":\"created\"}");
        new GelatoPartner(props(), t.http()).submit(ORDER);
        assertTrue(new ObjectMapper().readTree(t.sent.get(1).body()).path("items").path(0).path("pageCount").isMissingNode());
    }

    @Test
    void coverDimensionsAreReadFromTheProductApi() {
        String reply = "{\"productUid\":\"photobooks-hardcover_x\",\"pagesCount\":28,\"measureUnit\":\"mm\","
            + "\"wraparoundInsideSize\":{\"width\":468,\"height\":325,\"left\":0,\"top\":0,\"thickness\":17},"
            + "\"wraparoundEdgeSize\":{\"width\":434,\"height\":291,\"left\":17,\"top\":17,\"thickness\":3},"
            + "\"spineSize\":{\"width\":12,\"height\":291,\"left\":228,\"top\":17}}";
        Script s = new Script().reply(200, reply);
        var dims = new GelatoPartner(props(), s.http()).coverDimensions("photobooks-hardcover_x", 28).orElseThrow();
        assertEquals("https://product.gelatoapis.com/v3/products/photobooks-hardcover_x/cover-dimensions?pageCount=28", s.sent.get(0).url());
        assertEquals(468, dims.widthMm(), 0.001);
        assertEquals(325, dims.heightMm(), 0.001);
        assertEquals(12, dims.spineMm(), 0.001);
        assertEquals(17, dims.wrapMm(), 0.001);
        // No spine in the reply: the template's own figures are used instead.
        Script t = new Script().reply(200, "{\"measureUnit\":\"mm\",\"wraparoundInsideSize\":{\"width\":468,\"height\":325}}");
        assertTrue(new GelatoPartner(props(), t.http()).coverDimensions("x", 28).isEmpty());
    }

    @Test
    void softcoverCoversAreReadFromTheirBleedSize() {
        String reply = "{\"productUid\":\"photobooks-softcover_x\",\"pagesCount\":44,\"measureUnit\":\"mm\","
            + "\"bleedSize\":{\"width\":429.65,\"height\":286.0,\"left\":0,\"top\":0,\"thickness\":3},"
            + "\"contentBackSize\":{\"width\":210.0,\"height\":280.0,\"left\":3,\"top\":3},"
            + "\"spineSize\":{\"width\":3.65,\"height\":280.0,\"left\":213.0,\"top\":3},"
            + "\"contentFrontSize\":{\"width\":210.0,\"height\":280.0,\"left\":216.65,\"top\":3}}";
        var dims = new GelatoPartner(props(), new Script().reply(200, reply).http())
            .coverDimensions("photobooks-softcover_x", 40).orElseThrow();
        assertEquals(429.65, dims.widthMm(), 0.001);
        assertEquals(286, dims.heightMm(), 0.001);
        assertEquals(3.65, dims.spineMm(), 0.001);
        assertEquals(3, dims.wrapMm(), 0.001);
        assertEquals(213, dims.panelWidthMm(), 0.001);
        assertEquals(210, dims.faceWidthMm(), 0.001);
        assertEquals(280, dims.faceHeightMm(), 0.001);
        assertEquals(216.65, dims.frontFaceXMm(), 0.001);
    }

    @Test
    void hardcoverFacesSitInsideTheWrapBoardEdgeAndHinge() {
        // A live reply for the 210x280 hardcover at 30 pages.
        String reply = "{\"measureUnit\":\"mm\",\"wraparoundInsideSize\":{\"width\":478.0,\"height\":326.0,\"left\":0,\"top\":0,\"thickness\":17},"
            + "\"wraparoundEdgeSize\":{\"width\":444.0,\"height\":292.0,\"left\":17,\"top\":17,\"thickness\":3},"
            + "\"contentBackSize\":{\"width\":208.0,\"height\":286.0,\"left\":20,\"top\":20},"
            + "\"jointBackSize\":{\"width\":8,\"height\":286.0,\"left\":228.0,\"top\":20},"
            + "\"spineSize\":{\"width\":6,\"height\":286.0,\"left\":236.0,\"top\":20},"
            + "\"jointFrontSize\":{\"width\":8,\"height\":286.0,\"left\":242.0,\"top\":20},"
            + "\"contentFrontSize\":{\"width\":208.0,\"height\":286.0,\"left\":250,\"top\":20}}";
        var dims = new GelatoPartner(props(), new Script().reply(200, reply).http())
            .coverDimensions("photobooks-hardcover_x", 30).orElseThrow();
        assertEquals(17, dims.wrapMm(), 0.001);
        assertEquals(20, dims.faceInsetMm(), 0.001);
        assertEquals(8, dims.hingeMm(), 0.001);
        assertEquals(208, dims.faceWidthMm(), 0.001);
        assertEquals(286, dims.faceHeightMm(), 0.001);
        assertEquals(20, dims.backFaceXMm(), 0.001);
        assertEquals(236, dims.spineXMm(), 0.001);
        assertEquals(250, dims.frontFaceXMm(), 0.001);
    }

    @Test
    void booksAreSizedByTheirPaperFormat() {
        assertEquals("PaperFormat", GelatoCatalogue.sizeAttribute(java.util.Set.of("PaperFormat", "PaperType", "CoverType")));
        // A garment's own size still wins over a format.
        assertEquals("GarmentSize", GelatoCatalogue.sizeAttribute(java.util.Set.of("GarmentSize", "PaperFormat")));
    }
}
