package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The template gallery: the active print templates grouped by category, filtered by sector,
 * with a "Use it on…" picker when it is opened for one asset. Reads
 * {@code GET /api/client/templates} (os/fulfilment); it also mounts inside the asset drawer.
 * Core, because every tenant that adopts fulfilment wants it.
 */
@Component
public class DashboardCatalogWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "dashboardCatalog";
    }

    @Override
    public String displayName() {
        return "Dashboard: Template gallery";
    }

    @Override
    public String description() {
        return "Browse print and merch templates by category and sector, and pick one to put a design on.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("title", "Heading", OptionType.STRING, List.of(), "Print & merch"),
            new WidgetConfigOption("assetId", "Asset to put on a template (opens the Use it on picker)",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("assetKind",
                "Kind of the file being used (lists only the products it may go on; blank = products designed from the brand)",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("sector", "Sector filter to start on (blank = all)",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("myProductsUrl",
                "My products page for \"Make it mine\" and \"Open yours\" when that widget is not on this page (blank = only on the same page)",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("suggested",
                "Show a \"Suggested for you\" row on top: free-in-kit items first, then the logo-on-product ideas",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("categoryFilter", "Show category chips above the list", OptionType.BOOLEAN,
                List.of(), "false"),
            new WidgetConfigOption("instructions",
                "Starting instructions for \"Make it mine\" (for example \"Use my logo\")",
                OptionType.STRING, List.of(), ""));
    }
}
