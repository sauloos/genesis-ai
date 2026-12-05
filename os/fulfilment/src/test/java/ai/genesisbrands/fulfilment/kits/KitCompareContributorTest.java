package ai.genesisbrands.fulfilment.kits;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.StarterKit;
import ai.genesisbrands.fulfilment.StarterKitItem;
import ai.genesisbrands.fulfilment.StarterKitItemRepository;
import ai.genesisbrands.fulfilment.StarterKitRepository;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.service.compare.ProductCompareContributor;
import ai.genesisbrands.service.compare.ProductCompareContributor.Group;
import ai.genesisbrands.service.compare.ProductCompareContributor.Row;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KitCompareContributorTest {

    private final StarterKitRepository kits = mock(StarterKitRepository.class);
    private final StarterKitItemRepository items = mock(StarterKitItemRepository.class);
    private final PrintTemplateRepository templates = mock(PrintTemplateRepository.class);
    private final KitCompareContributor contributor =
        new KitCompareContributor(kits, items, templates, new ObjectMapper());

    @Test
    void packagesGetDesignedFreeAndOnceCreditPlansGetMonthlyCredit() {
        List<PrintTemplate> shop = new ArrayList<>();
        for (String n : List.of("Business cards", "Flyer", "Letterhead", "Mug")) shop.add(template(n));
        when(templates.findByActiveTrueOrderByCategoryAscNameAsc()).thenReturn(shop);

        StarterKit essential = kit("k1", "[\"package.basic\"]", "25", "ONCE");
        StarterKit premium = kit("k2", "[\"package.high\"]", null, null);
        StarterKit growth = kit("k3", "[\"plan.growth\"]", "10", "MONTHLY");
        when(kits.findByActiveTrue()).thenReturn(List.of(essential, premium, growth));
        when(items.findByKitIdOrderBySortOrderAsc("k1")).thenReturn(List.of(
            item("Business cards", StarterKitItem.DRAFT, 100, null),
            item("Letterhead", StarterKitItem.DIGITAL, 0, null),
            item("Mug", StarterKitItem.DRAFT, 0, "[\"cafe\"]")));
        when(items.findByKitIdOrderBySortOrderAsc("k2")).thenReturn(
            shop.stream().map(t -> item(t.getName(), StarterKitItem.DRAFT, 50, null)).toList());
        when(items.findByKitIdOrderBySortOrderAsc("k3")).thenReturn(List.of());

        List<Group> groups = contributor.rows(new ProductCompareContributor.Context(null,
            List.of(option("ess", "package.basic", null), option("prem", "package.high", null),
                option("gro", "plan.growth", "month")), true, null));

        Group keep = groups.stream().filter(g -> g.key().equals("keep")).findFirst().orElseThrow();
        Row designed = row(keep, "designed");
        assertEquals("2", designed.cells().get("ess").text());
        assertEquals("1 digital file and 1 print product, plus ones for your type of business",
            designed.cells().get("ess").sub());
        assertEquals("All 4", designed.cells().get("prem").text());
        assertEquals("100 business cards", row(keep, "free-items").cells().get("ess").text());
        assertEquals("$25", row(keep, "print-credit").cells().get("ess").text());

        Group plan = groups.stream().filter(g -> g.key().equals("plan")).findFirst().orElseThrow();
        Row monthly = row(plan, "monthly-print-credit");
        assertEquals("$10 a month", monthly.cells().get("gro").text());
        assertEquals("None", monthly.cells().get(ProductCompareContributor.NONE).text());
        assertTrue(!monthly.cells().containsKey("ess"));
    }

    private static Row row(Group g, String key) {
        return g.rows().stream().filter(r -> r.key().equals(key)).findFirst().orElseThrow();
    }

    private static PrintTemplate template(String name) {
        PrintTemplate t = new PrintTemplate();
        t.setId("t-" + name);
        t.setName(name);
        t.setActive(true);
        return t;
    }

    @Test
    void freeItemsReadNaturally() {
        assertEquals("100 business cards", KitCompareContributor.quantity(100, "Business card"));
        assertEquals("1 hardcover brand book", KitCompareContributor.quantity(1, "Hardcover brand book"));
        assertEquals("2 hardcover brand books", KitCompareContributor.quantity(2, "Hardcover brand book"));
        assertEquals("100 A5 flyers", KitCompareContributor.quantity(100, "Flyer A5"));
        assertEquals("50 die-cut stickers", KitCompareContributor.quantity(50, "Die-cut stickers"));
        assertEquals("2 mailer boxes", KitCompareContributor.quantity(2, "Mailer box"));
        assertEquals("6 social post templates (6)", KitCompareContributor.quantity(6, "Social post templates (6)"));
    }

    @Test
    void aFreeBookIsNamedForTheBrandBookItPrints() {
        PrintTemplate book = template("Premium hardcover photo book");
        book.setPrintSpecJson("{\"accepts\":[\"brand-book\"],\"productName\":\"Premium {made}\"}");
        assertEquals("1 premium brand book", KitCompareContributor.quantity(1, KitCompareContributor.kitName(book)));
        assertEquals("Business card", KitCompareContributor.kitName(template("Business card")));
    }

    private static StarterKitItem item(String template, String kind, int free, String sectors) {
        StarterKitItem i = new StarterKitItem();
        i.setTemplateId("t-" + template);
        i.setKind(kind);
        i.setFreeQty(free);
        i.setSectorTagsJson(sectors);
        return i;
    }

    private static StarterKit kit(String id, String codes, String credit, String cadence) {
        StarterKit k = new StarterKit();
        k.setId(id);
        k.setActive(true);
        k.setPackageCodesJson(codes);
        if (credit != null) k.setPrintCreditAmount(new BigDecimal(credit));
        k.setPrintCreditCurrency("usd");
        k.setPrintCreditCadence(cadence);
        return k;
    }

    private static ProductOption option(String id, String grant, String interval) {
        ProductOption o = new ProductOption();
        o.setId(id);
        o.setGrantKey(grant);
        o.setBillingInterval(interval);
        return o;
    }
}
