package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Renders a single configured Product as a row of selectable option cards (tiers) — e.g.
 * a one-time package's Essential/Premium/Ultimate options, or a subscription's monthly
 * plans. Tier selection only; no payment processing (a separate widget handles that).
 * Generic and tenant-agnostic: which Product it renders is just a config value, authored
 * via the Products admin page.
 */
@Component
public class ProductOptionsWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "productOptions";
    }

    @Override
    public String displayName() {
        return "Product Options";
    }

    @Override
    public String description() {
        return "Selectable option cards (tiers) for a single configured product. Selection only, no payment.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("productId", "Product", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("heading", "Heading (optional)", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("required", "Require a selection before the page can advance", OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("layout", "Layout", OptionType.SELECT, List.of("list", "compare"), "list"),
            new WidgetConfigOption("recommendedKey", "Recommended option: its grant key or id (compare layout)", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("currentGrantKey", "Grant key of the client's current plan (shows Your current plan and Upgrade)", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("showSummary", "Order summary under the options (chosen direction, package, price)", OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("compareAgainst", "Compare layout: column the others are measured against (owned = what the client has; honeymoon = what their package includes for its first days)", OptionType.SELECT, List.of("", "owned", "honeymoon"), ""),
            new WidgetConfigOption("timeline", "Compare layout: show the first-days timeline (package today, plan charged later)", OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("noneLabel", "Compare layout: add a column for choosing nothing, with this name (e.g. No plan)", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("noneDescription", "Compare layout: one line under the no-choice column's name", OptionType.STRING, List.of(), "")
        );
    }
}
