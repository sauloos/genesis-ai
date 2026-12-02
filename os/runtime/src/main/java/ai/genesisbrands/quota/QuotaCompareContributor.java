package ai.genesisbrands.quota;

import ai.genesisbrands.model.Product;
import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.model.SubscriptionTier;
import ai.genesisbrands.repository.ProductOptionRepository;
import ai.genesisbrands.repository.ProductRepository;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import ai.genesisbrands.service.compare.ProductCompareContributor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.ToIntFunction;

/**
 * Core comparison rows from the ability tiers ({@code subscription_tiers}): what a plan gives each
 * month, and what a package includes for its first days (its honeymoon tier). The numbers are read
 * per request, so an admin's tier edit shows at once.
 */
@Component
public class QuotaCompareContributor implements ProductCompareContributor {

    private final SubscriptionTierRepository tiers;
    private final ProductOptionRepository options;
    private final QuotaProperties props;
    private final ProductRepository products;

    public QuotaCompareContributor(SubscriptionTierRepository tiers, ProductOptionRepository options,
                                   QuotaProperties props, ProductRepository products) {
        this.tiers = tiers;
        this.options = options;
        this.props = props;
        this.products = products;
    }

    @Override
    public List<Group> rows(Context ctx) {
        Map<String, SubscriptionTier> planTiers = new LinkedHashMap<>();
        Map<String, SubscriptionTier> firstDays = new LinkedHashMap<>();
        int days = 0;
        for (ProductOption o : ctx.options()) {
            if (recurring(o)) {
                tierFor(o.getGrantKey()).ifPresent(t -> planTiers.put(o.getId(), t));
            } else if (o.getHoneymoonTierKey() != null && o.getHoneymoonDays() > 0) {
                Optional<SubscriptionTier> t = tiers.findById(o.getHoneymoonTierKey());
                if (t.isPresent()) {
                    firstDays.put(o.getId(), t.get());
                    days = Math.max(days, o.getHoneymoonDays());
                }
            }
        }
        List<Group> groups = new ArrayList<>();
        if (!planTiers.isEmpty()) groups.add(planGroup(planTiers, ctx.includeNone()));
        if (!firstDays.isEmpty()) groups.add(firstDaysGroup(firstDays, days));
        return groups;
    }

    private Group planGroup(Map<String, SubscriptionTier> byOption, boolean includeNone) {
        List<Row> rows = new ArrayList<>(quotaRows(byOption));
        Map<String, Cell> consultant = rows.get(0).cells();
        Map<String, Cell> rollover = new LinkedHashMap<>();
        byOption.forEach((id, t) -> rollover.put(id, Cell.text(t.getRolloverMaxWeeks() > 0
            ? "Up to " + t.getRolloverMaxWeeks() + (t.getRolloverMaxWeeks() == 1 ? " week" : " weeks") : "No")));
        if (includeNone) {
            consultant.put(NONE, new Cell("Light, " + forPeriod(props.getGraceDays()), "No new designs",
                (double) props.getGraceConsultantRoundsPerWeek(), null));
            rows.get(1).cells().put(NONE, Cell.count("None", 0));
            rows.get(2).cells().put(NONE, Cell.count("None", 0));
            rollover.put(NONE, Cell.text("No"));
        }
        rows.add(new Row("rollover", "Unused conversations carry over", null, 60, rollover));
        return new Group(GROUP_PLAN, null, null, "keep", 30, rows);
    }

    private Group firstDaysGroup(Map<String, SubscriptionTier> byOption, int days) {
        List<Row> rows = new ArrayList<>(quotaRows(byOption));
        Map<String, Cell> same = new LinkedHashMap<>();
        byOption.forEach((id, t) -> planNamed(t.getTierKey()).ifPresent(p -> same.put(id,
            Cell.text(p.getName() + " (" + money(p.getPriceCents(), p.getCurrency()) + "/" + shortInterval(p) + ")"))));
        if (!same.isEmpty()) rows.add(new Row("same-as-plan", "Same as the plan", null, 40, same));
        return new Group(GROUP_FIRST_DAYS, "Included for your first " + days + " days", null, "period", 20, rows);
    }

    private static List<Row> quotaRows(Map<String, SubscriptionTier> byOption) {
        return new ArrayList<>(List.of(
            row("consultant", "Consultant conversations", 10, byOption, SubscriptionTier::getConsultantRoundsPerWeek, "a week"),
            row("improvements", "Improvements to your brand", 20, byOption, SubscriptionTier::getImprovementRunsPerMonth, "a month"),
            new Row("new-designs", "New designs", "Social posts or shop products", 30,
                cells(byOption, SubscriptionTier::getSocialAssetsPerMonth, "a month"))));
    }

    private static Row row(String key, String label, int order, Map<String, SubscriptionTier> byOption,
                           ToIntFunction<SubscriptionTier> f, String per) {
        return new Row(key, label, null, order, cells(byOption, f, per));
    }

    private static Map<String, Cell> cells(Map<String, SubscriptionTier> byOption, ToIntFunction<SubscriptionTier> f,
                                           String per) {
        Map<String, Cell> cells = new LinkedHashMap<>();
        byOption.forEach((id, t) -> {
            int n = f.applyAsInt(t);
            cells.put(id, Cell.count(n > 0 ? n + " " + per : "None", n));
        });
        return cells;
    }

    private Optional<SubscriptionTier> tierFor(String grantKey) {
        String tierKey = grantKey == null ? null : props.getGrantTiers().get(grantKey);
        return tierKey == null ? Optional.empty() : tiers.findById(tierKey);
    }

    /** The cheapest active plan option whose grant maps to this tier. */
    private Optional<ProductOption> planNamed(String tierKey) {
        return props.getGrantTiers().entrySet().stream()
            .filter(e -> e.getValue().equals(tierKey))
            .flatMap(e -> options.findByGrantKey(e.getKey()).stream())
            // Only plans a client can buy today: an old option in a retired product may map to the same tier.
            .filter(o -> o.isActive() && recurring(o)
                && products.findById(o.getProductId()).map(Product::isActive).orElse(false))
            .min(Comparator.comparingLong(ProductOption::getPriceCents));
    }

    private static boolean recurring(ProductOption o) {
        return o.getBillingInterval() != null && !o.getBillingInterval().isBlank();
    }

    private static String forPeriod(int days) {
        if (days >= 360 && days <= 370) return "for a year";
        if (days % 30 == 0 && days <= 330) return "for " + (days / 30) + (days == 30 ? " month" : " months");
        return "for " + days + " days";
    }

    private static String shortInterval(ProductOption o) {
        return switch (o.getBillingInterval().toLowerCase()) {
            case "year", "yearly", "annual" -> "yr";
            case "week", "weekly" -> "wk";
            default -> "mo";
        };
    }

    static String money(long cents, String currency) {
        String symbol = currency == null || currency.equalsIgnoreCase("usd") ? "$" : currency.toUpperCase() + " ";
        return cents % 100 == 0 ? symbol + (cents / 100) : symbol + String.format("%.2f", cents / 100.0);
    }
}
