package ai.genesisbrands.fulfilment.routing;

import ai.genesisbrands.fulfilment.PartnerRoute;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Pure rule resolution for {@link PartnerRoute}s. Of the active rules matching a category and
 * country, only the most specific tier applies (exact category + exact country, then category +
 * {@code *}, then {@code *} + country, then {@code *} + {@code *}); within a tier, lower
 * {@code priority} comes first and the partner lists are concatenated without repeats.
 */
public final class PartnerRouteResolver {

    private static final ObjectMapper JSON = new ObjectMapper();

    private PartnerRouteResolver() {}

    /** The partner ids the winning tier names, in order; empty when no rule matches. */
    public static List<String> resolve(List<PartnerRoute> rules, String category, String country) {
        String cat = category == null ? "" : category.trim().toLowerCase(Locale.ROOT);
        String ctry = country == null ? "" : country.trim().toUpperCase(Locale.ROOT);
        List<PartnerRoute> matching = rules.stream()
            .filter(PartnerRoute::isActive)
            .filter(r -> matches(r.getCategory(), cat, true) && matches(r.getCountry(), ctry, false))
            .toList();
        if (matching.isEmpty()) return List.of();
        int best = matching.stream().mapToInt(PartnerRouteResolver::tier).min().getAsInt();
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        matching.stream().filter(r -> tier(r) == best)
            .sorted(Comparator.comparingInt(PartnerRoute::getPriority))
            .forEach(r -> ids.addAll(partnerIds(r)));
        return new ArrayList<>(ids);
    }

    /** 0 exact/exact, 1 category only, 2 country only, 3 catch-all. */
    static int tier(PartnerRoute r) {
        boolean anyCat = PartnerRoute.ANY.equals(r.getCategory());
        boolean anyCountry = PartnerRoute.ANY.equals(r.getCountry());
        if (!anyCat && !anyCountry) return 0;
        if (!anyCat) return 1;
        if (!anyCountry) return 2;
        return 3;
    }

    private static boolean matches(String ruleValue, String actual, boolean lower) {
        if (ruleValue == null || ruleValue.isBlank() || PartnerRoute.ANY.equals(ruleValue)) return true;
        return (lower ? ruleValue.trim().toLowerCase(Locale.ROOT) : ruleValue.trim().toUpperCase(Locale.ROOT)).equals(actual);
    }

    public static List<String> partnerIds(PartnerRoute r) {
        if (r.getPartnerIdsJson() == null || r.getPartnerIdsJson().isBlank()) return List.of();
        try {
            return JSON.readValue(r.getPartnerIdsJson(), new TypeReference<List<String>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }
}
