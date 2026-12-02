package ai.genesisbrands.service;

import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.repository.ProductOptionRepository;

import java.util.Optional;

/**
 * What it costs to move from the one-direction package (Essential, {@code package.basic}) to the
 * all-directions package (Professional, {@code package.medium}): the difference between the two
 * package options' own prices, read from the product catalogue and never hardcoded. A client who
 * already paid for Essential must not pay for it twice.
 */
public final class PackageUpgrade {

    private PackageUpgrade() {}

    /** The upgrade price in the Professional option's currency. */
    public record Price(long cents, String currency) {}

    /**
     * Professional minus Essential. When the catalogue has no active Essential option, the full
     * Professional price. Empty when there is no active, priced Professional option, or when
     * Professional does not cost more than Essential (there is nothing sensible to charge).
     */
    public static Optional<Price> difference(ProductOptionRepository options) {
        // The upgrade product itself carries package.medium at the (lower) difference price, so the full
        // Professional price is the dearest active option for that key.
        ProductOption pro = options.findByGrantKey(DirectionEntitlements.MEDIUM).stream()
            .filter(ProductOption::isActive).max(java.util.Comparator.comparingLong(ProductOption::getPriceCents)).orElse(null);
        if (pro == null || pro.getPriceCents() <= 0) return Optional.empty();
        ProductOption essential = firstActive(options, DirectionEntitlements.BASIC);
        if (essential == null || essential.getPriceCents() <= 0) {
            return Optional.of(new Price(pro.getPriceCents(), pro.getCurrency()));
        }
        if (!sameCurrency(pro.getCurrency(), essential.getCurrency())) return Optional.empty();
        long diff = pro.getPriceCents() - essential.getPriceCents();
        return diff > 0 ? Optional.of(new Price(diff, pro.getCurrency())) : Optional.empty();
    }

    private static ProductOption firstActive(ProductOptionRepository options, String grantKey) {
        return options.findByGrantKey(grantKey).stream().filter(ProductOption::isActive).findFirst().orElse(null);
    }

    private static boolean sameCurrency(String a, String b) {
        return (a == null ? "usd" : a).equalsIgnoreCase(b == null ? "usd" : b);
    }
}
