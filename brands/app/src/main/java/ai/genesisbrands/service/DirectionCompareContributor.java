package ai.genesisbrands.service;

import ai.genesisbrands.model.ProductOption;
import ai.genesisbrands.service.compare.ProductCompareContributor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Genesis Brands' comparison rows for its brand packages: which of the three directions the
 * client owns, whether they can switch their main direction, and which directions come with full
 * files. Follows {@link DirectionEntitlements}: Essential owns the one it chooses, Professional and
 * Premium all three. Switching is a package trait, so plans get no row here.
 */
@Component
public class DirectionCompareContributor implements ProductCompareContributor {

    @Override
    public List<Group> rows(Context ctx) {
        Map<String, Cell> owned = new LinkedHashMap<>();
        Map<String, Cell> switching = new LinkedHashMap<>();
        Map<String, Cell> files = new LinkedHashMap<>();
        for (ProductOption o : ctx.options()) {
            String key = o.getGrantKey();
            if (key == null) continue;
            switch (key) {
                case DirectionEntitlements.BASIC -> {
                    owned.put(o.getId(), Cell.count("The one you choose", 1));
                    switching.put(o.getId(), Cell.count("No", 0));
                    files.put(o.getId(), Cell.text("For your direction"));
                }
                case DirectionEntitlements.MEDIUM -> {
                    owned.put(o.getId(), Cell.count("All 3", 3));
                    switching.put(o.getId(), Cell.count("Yes, a few times", 1));
                    files.put(o.getId(), Cell.text("For all 3"));
                }
                case DirectionEntitlements.HIGH -> {
                    owned.put(o.getId(), Cell.count("All 3", 3));
                    switching.put(o.getId(), Cell.count("Any time", 2));
                    files.put(o.getId(), Cell.text("For all 3"));
                }
                default -> { }
            }
        }
        if (owned.isEmpty()) return List.of();
        List<Row> rows = new ArrayList<>(List.of(
            new Row("directions", "Brand directions you own", null, 10, owned),
            new Row("switch-direction", "Switch your main direction", null, 20, switching),
            new Row("brand-files", "Logo files, colours, fonts, brand book PDF", null, 30, files)));
        return List.of(new Group(GROUP_KEEP, "Yours to keep", null, "keep", 10, rows));
    }
}
