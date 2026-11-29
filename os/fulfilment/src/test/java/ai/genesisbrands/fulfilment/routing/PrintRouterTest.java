package ai.genesisbrands.fulfilment.routing;

import ai.genesisbrands.fulfilment.PartnerRoute;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartner;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrintRouterTest {

    private static PartnerRoute rule(String category, String country, int priority, boolean active, String... ids) {
        PartnerRoute r = new PartnerRoute();
        r.setCategory(category);
        r.setCountry(country);
        r.setPriority(priority);
        r.setActive(active);
        r.setPartnerIdsJson("[" + String.join(",", java.util.Arrays.stream(ids).map(i -> "\"" + i + "\"").toList()) + "]");
        return r;
    }

    @Test
    void exactCategoryAndCountryBeatsWildcards() {
        List<PartnerRoute> rules = List.of(
            rule("*", "*", 0, true, "z"),
            rule("stationery", "*", 0, true, "b"),
            rule("*", "GB", 0, true, "c"),
            rule("stationery", "GB", 0, true, "a"));
        assertEquals(List.of("a"), PartnerRouteResolver.resolve(rules, "stationery", "GB"));
        assertEquals(List.of("b"), PartnerRouteResolver.resolve(rules, "stationery", "US"));
        assertEquals(List.of("c"), PartnerRouteResolver.resolve(rules, "signage", "GB"));
        assertEquals(List.of("z"), PartnerRouteResolver.resolve(rules, "signage", "US"));
    }

    @Test
    void sameTierConcatenatesByPriorityWithoutRepeats() {
        List<PartnerRoute> rules = List.of(
            rule("stationery", "*", 5, true, "b", "c"),
            rule("stationery", "*", 1, true, "a", "b"));
        assertEquals(List.of("a", "b", "c"), PartnerRouteResolver.resolve(rules, "stationery", "FR"));
    }

    @Test
    void inactiveRulesAndCaseAreHandled() {
        List<PartnerRoute> rules = List.of(rule("Stationery", "gb", 0, true, "a"), rule("stationery", "GB", 0, false, "x"));
        assertEquals(List.of("a"), PartnerRouteResolver.resolve(rules, "STATIONERY", "GB"));
        assertTrue(PartnerRouteResolver.resolve(rules, "signage", "GB").isEmpty());
    }

    @Test
    void malformedPartnerListIsEmpty() {
        PartnerRoute r = rule("*", "*", 0, true);
        r.setPartnerIdsJson("not json");
        assertTrue(PartnerRouteResolver.resolve(List.of(r), "x", "GB").isEmpty());
    }

    // ---- router ranking

    private record Fake(String id, boolean configured, boolean supports, BigDecimal cost, Integer days) implements PrintPartner {
        public String partnerId() { return id; }
        public String displayName() { return id; }
        public boolean configured() { return configured; }
        public boolean supports(String sku, String country) { return supports; }
        public PartnerQuote quote(PartnerOrder o) {
            return new PartnerQuote(id, "GBP", List.of(), BigDecimal.ZERO, cost, days, days, null);
        }
        public PartnerStatus submit(PartnerOrder o) { return null; }
        public PartnerStatus status(String r) { return null; }
        public boolean cancel(String r) { return false; }
    }

    private static PrintTemplate template(String category, String skusJson) {
        PrintTemplate t = new PrintTemplate();
        t.setCategory(category);
        t.setPartnerSkusJson(skusJson);
        return t;
    }

    private static DefaultPrintRouter router(PrintPartner... partners) {
        return new DefaultPrintRouter(null, () -> List.of(partners));
    }

    @Test
    void rulesFirstThenCapabilityFallbackByCostThenLeadTime() {
        PrintPartner a = new Fake("a", true, true, new BigDecimal("30"), 5);
        PrintPartner b = new Fake("b", true, true, new BigDecimal("20"), 9);
        PrintPartner c = new Fake("c", true, true, new BigDecimal("20"), 4);
        PrintTemplate t = template("stationery", "{\"a\":\"A1\",\"b\":\"B1\",\"c\":\"C1\"}");
        List<PrintPartner> out = router(a, b, c).rank(t, "GB",
            List.of(rule("stationery", "*", 0, true, "a")), p -> p.quote(null));
        assertEquals(List.of("a", "c", "b"), out.stream().map(PrintPartner::partnerId).toList());
    }

    @Test
    void skipsUnconfiguredUnsupportedAndSkuLessPartnersAndDigitalTemplates() {
        PrintPartner off = new Fake("off", false, true, null, null);
        PrintPartner no = new Fake("no", true, false, null, null);
        PrintPartner nosku = new Fake("nosku", true, true, null, null);
        PrintPartner ok = new Fake("ok", true, true, null, null);
        PrintTemplate t = template("stationery", "{\"off\":\"X\",\"no\":\"X\",\"ok\":\"X\"}");
        assertEquals(List.of("ok"), router(off, no, nosku, ok).rank(t, "GB", List.of(), null).stream().map(PrintPartner::partnerId).toList());
        t.setDigitalOnly(true);
        assertTrue(router(ok).rank(t, "GB", List.of(), null).isEmpty());
    }

    @Test
    void ruleNamingUnusablePartnerFallsThrough() {
        PrintPartner ok = new Fake("ok", true, true, null, null);
        PrintTemplate t = template("signage", "{\"ok\":\"X\"}");
        List<PrintPartner> out = router(ok).rank(t, "GB", List.of(rule("*", "*", 0, true, "missing")), null);
        assertEquals(List.of("ok"), out.stream().map(PrintPartner::partnerId).toList());
        assertEquals(Map.of("ok", "X").get("ok"), PartnerSkus.skuFor(t, "ok").orElseThrow());
    }
}
