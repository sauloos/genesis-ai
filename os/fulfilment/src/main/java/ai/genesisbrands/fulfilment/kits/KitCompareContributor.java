package ai.genesisbrands.fulfilment.kits;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.StarterKit;
import ai.genesisbrands.fulfilment.StarterKitItem;
import ai.genesisbrands.fulfilment.StarterKitItemRepository;
import ai.genesisbrands.fulfilment.StarterKitRepository;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.service.compare.ProductCompareContributor;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Comparison rows from the starter kits: how many products are designed for the client and ready
 * to order, what they can claim free in the shop, and the print credit (once with a package,
 * monthly with a plan). Read from the live kits per request, so an admin's kit edit shows at once.
 */
@Component
public class KitCompareContributor implements ProductCompareContributor {

    static final String KEEP_LABEL = "Yours to keep";

    private final StarterKitRepository kits;
    private final StarterKitItemRepository items;
    private final PrintTemplateRepository templates;
    private final ObjectMapper json;

    public KitCompareContributor(StarterKitRepository kits, StarterKitItemRepository items,
                                 PrintTemplateRepository templates, ObjectMapper json) {
        this.kits = kits;
        this.items = items;
        this.templates = templates;
        this.json = json;
    }

    @Override
    public List<Group> rows(Context ctx) {
        List<StarterKit> active = kits.findByActiveTrue();
        if (active.isEmpty()) return List.of();
        Map<String, PrintTemplate> shop = templates.findByActiveTrueOrderByCategoryAscNameAsc().stream()
            .collect(Collectors.toMap(PrintTemplate::getId, Function.identity(), (a, b) -> a, LinkedHashMap::new));

        Map<String, Cell> designed = new LinkedHashMap<>();
        Map<String, Cell> free = new LinkedHashMap<>();
        Map<String, Cell> creditOnce = new LinkedHashMap<>();
        Map<String, Cell> creditMonthly = new LinkedHashMap<>();
        boolean anyPlan = false;

        for (ProductOption o : ctx.options()) {
            if (o.getGrantKey() == null) continue;
            boolean recurring = o.getBillingInterval() != null && !o.getBillingInterval().isBlank();
            anyPlan |= recurring;
            List<StarterKit> mine = active.stream().filter(k -> codes(k).contains(o.getGrantKey())).toList();
            if (mine.isEmpty()) continue;

            Map<String, StarterKitItem> byTemplate = new LinkedHashMap<>();
            for (StarterKit k : mine) {
                for (StarterKitItem i : items.findByKitIdOrderBySortOrderAsc(k.getId())) {
                    if (!shop.containsKey(i.getTemplateId())) continue;
                    byTemplate.merge(i.getTemplateId(), i, (a, b) -> a.getFreeQty() >= b.getFreeQty() ? a : b);
                }
            }
            if (!byTemplate.isEmpty()) designed.put(o.getId(), designedCell(byTemplate.values(), shop));
            List<StarterKitItem> freebies = byTemplate.values().stream().filter(i -> i.getFreeQty() > 0).toList();
            if (!freebies.isEmpty()) free.put(o.getId(), freeCell(freebies, shop));

            BigDecimal once = BigDecimal.ZERO, monthly = BigDecimal.ZERO;
            String currency = null;
            for (StarterKit k : mine) {
                if (k.getPrintCreditAmount() == null || k.getPrintCreditAmount().signum() <= 0) continue;
                currency = currency == null ? k.getPrintCreditCurrency() : currency;
                if (StarterKit.CADENCE_MONTHLY.equalsIgnoreCase(k.getPrintCreditCadence())) {
                    monthly = monthly.add(k.getPrintCreditAmount());
                } else {
                    once = once.add(k.getPrintCreditAmount());
                }
            }
            if (once.signum() > 0) creditOnce.put(o.getId(), moneyCell(once, currency, ""));
            if (monthly.signum() > 0) creditMonthly.put(o.getId(), moneyCell(monthly, currency, " a month"));
        }

        List<Group> groups = new ArrayList<>();
        List<Row> keep = new ArrayList<>();
        if (!designed.isEmpty()) keep.add(new Row("designed", "Designed for you, ready to order",
            "Anything else in the shop takes 1 design from your monthly allowance", 40, designed));
        if (!free.isEmpty()) keep.add(new Row("free-items", "Free to claim in the shop", null, 50, free));
        if (!creditOnce.isEmpty()) keep.add(new Row("print-credit", "Print credit", null, 55, creditOnce));
        if (!keep.isEmpty()) groups.add(new Group(GROUP_KEEP, KEEP_LABEL, null, "keep", 10, keep));

        if (!creditMonthly.isEmpty()) {
            if (ctx.includeNone() && anyPlan) creditMonthly.put(NONE, Cell.count("None", 0));
            groups.add(new Group(GROUP_PLAN, null, null, "keep", 30,
                List.of(new Row("monthly-print-credit", "Print credit", "To spend in the shop", 40, creditMonthly))));
        }
        return groups;
    }

    private static Cell designedCell(Iterable<StarterKitItem> kitItems, Map<String, PrintTemplate> shop) {
        int digital = 0, print = 0, general = 0;
        boolean sectorItems = false;
        Set<String> ids = new LinkedHashSet<>();
        for (StarterKitItem i : kitItems) {
            ids.add(i.getTemplateId());
            PrintTemplate t = shop.get(i.getTemplateId());
            boolean sector = i.getSectorTagsJson() != null && !i.getSectorTagsJson().isBlank()
                && !i.getSectorTagsJson().trim().equals("[]");
            if (sector) { sectorItems = true; continue; }
            general++;
            if (StarterKitItem.DIGITAL.equals(i.getKind()) || t.isDigitalOnly()) digital++; else print++;
        }
        if (ids.containsAll(shop.keySet())) {
            return new Cell("All " + shop.size(), "Every product in the shop", (double) shop.size(), null);
        }
        List<String> parts = new ArrayList<>();
        if (digital > 0) parts.add(digital + (digital == 1 ? " digital file" : " digital files"));
        if (print > 0) parts.add(print + (print == 1 ? " print product" : " print products"));
        String sub = String.join(" and ", parts);
        if (sectorItems) sub = (sub.isEmpty() ? "" : sub + ", ") + "plus ones for your type of business";
        return new Cell(String.valueOf(general), sub.isEmpty() ? null : sub, (double) general, null);
    }

    private static Cell freeCell(List<StarterKitItem> freebies, Map<String, PrintTemplate> shop) {
        // Lead with the biggest quantity (100 premium business cards before 50 stickers before 1 book).
        List<String> names = freebies.stream()
            .sorted(java.util.Comparator.comparingInt(StarterKitItem::getFreeQty).reversed())
            .map(i -> quantity(i.getFreeQty(), kitName(shop.get(i.getTemplateId())))).toList();
        String sub = names.size() > 1 ? String.join(", ", names.subList(1, names.size())) : null;
        return new Cell(names.get(0), sub, (double) freebies.size(), null);
    }

    private static Cell moneyCell(BigDecimal amount, String currency, String suffix) {
        long cents = amount.movePointRight(2).longValue();
        String symbol = currency == null || currency.equalsIgnoreCase("usd") ? "$" : currency.toUpperCase() + " ";
        String text = cents % 100 == 0 ? symbol + (cents / 100) : symbol + String.format("%.2f", cents / 100.0);
        return new Cell(text + suffix, null, (double) cents, "money");
    }

    /**
     * "100 business cards", "2 hardcover brand books", "100 A5 flyers", "1 framed brand print": a paper
     * size at the end of a shop name moves to the front, and a count other than 1 takes the plural.
     */
    static String quantity(int qty, String name) {
        String n = name == null ? "" : name.trim();
        java.util.regex.Matcher size = java.util.regex.Pattern.compile("^(.+) ([AB]\\d+)$").matcher(n);
        n = size.matches() ? size.group(2) + " " + lower(size.group(1)) : lower(n);
        if (qty != 1 && !n.isEmpty() && !n.endsWith(")") && !n.endsWith("s")) {
            if (n.endsWith("x") || n.endsWith("ch") || n.endsWith("sh")) n += "es";
            else if (n.matches(".*[^aeiou]y$")) n = n.substring(0, n.length() - 1) + "ies";
            else n += "s";
        }
        return qty + " " + n;
    }

    /** A book that prints the client's own file is named for what it holds ("Premium brand book"). */
    static String kitName(PrintTemplate t) {
        String asIs = ai.genesisbrands.fulfilment.templates.AcceptedKinds.productName(t);
        return asIs != null ? asIs : t.getName();
    }

    private static String lower(String name) {
        return name == null || name.isEmpty() ? "" : Character.toLowerCase(name.charAt(0)) + name.substring(1);
    }

    private Set<String> codes(StarterKit k) {
        if (k.getPackageCodesJson() == null || k.getPackageCodesJson().isBlank()) return Set.of();
        try {
            return new LinkedHashSet<>(json.readValue(k.getPackageCodesJson(), new TypeReference<List<String>>() {}));
        } catch (Exception e) {
            return Set.of();
        }
    }
}
