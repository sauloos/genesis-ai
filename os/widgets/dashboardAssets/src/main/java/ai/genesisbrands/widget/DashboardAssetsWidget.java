package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The client's Brand kit: every deliverable (brand book PDFs, logo zips, locked until payment),
 * stored asset and print resource in one library, with stage chips, filters and an asset drawer.
 * Fetches {@code /api/client/library} client-side, always scoped to the session's user.
 */
@Component
public class DashboardAssetsWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "dashboardAssets";
    }

    @Override
    public String displayName() {
        return "Dashboard: Brand kit";
    }

    @Override
    public String description() {
        return "The signed-in visitor's brand kit: deliverables, designs and print items by stage, with downloads and Use it on.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("upgradeUrl", "Unlock link (page for buying a locked variant)",
                OptionType.STRING, List.of(), "/live/subscribe"),
            new WidgetConfigOption("title", "Heading", OptionType.STRING, List.of(), "Your brand kit"),
            new WidgetConfigOption("defaultFilter", "Filter to start on", OptionType.SELECT,
                List.of("all", "designs", "print"), "all"),
            new WidgetConfigOption("showPrices", "Show \"from\" prices on print items", OptionType.BOOLEAN,
                List.of(), "true"),
            new WidgetConfigOption("showAllProducts",
                "Offer \"All products\" (catalogue items the client can design from their monthly allowance)",
                OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("showPrintTab", "Show the Print & merch filter", OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("designStatusOnly",
                "Brand kit mode: products show Draft or Ready only (no order stages), with Track orders and Make something new links",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("ordersUrl", "Where \"Track orders\" goes (design-status mode)", OptionType.STRING,
                List.of(), "/live/orders"),
            new WidgetConfigOption("shopUrl", "Where \"Make something new\" goes (design-status mode)", OptionType.STRING,
                List.of(), "/live/shop"),
            new WidgetConfigOption("supportEmail", "Support email (failed items link to it)", OptionType.STRING,
                List.of(), ""),
            new WidgetConfigOption("supportUrl", "Support page (used instead of the email when set)",
                OptionType.STRING, List.of(), ""));
    }
}
