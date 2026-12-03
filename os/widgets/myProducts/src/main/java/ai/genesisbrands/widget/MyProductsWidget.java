package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * My products: the client's products on a shelf (status filters, "Add a product", "Ideas for your
 * brand") and a drawer per product (photos, artwork per side, what it was made from, order).
 * Backed by {@code /api/client/products} and {@code /api/client/resources} (os/fulfilment).
 * Ordering mounts the resourceStudio widget in the drawer. Core, because every tenant that adopts
 * fulfilment wants it.
 */
@Component
public class MyProductsWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "myProducts";
    }

    @Override
    public String displayName() {
        return "My products";
    }

    @Override
    public String description() {
        return "The client's products with their status, a drawer per product to see the artwork and order, and ideas made from their logo.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("title", "Heading", OptionType.STRING, List.of(), "My products"),
            new WidgetConfigOption("defaultFilter", "Filter shown first", OptionType.SELECT,
                List.of("all", "included", "drafts", "ordered"), "all"),
            new WidgetConfigOption("showIdeas", "Show \"Ideas for your brand\" (the logo on products not made yet)",
                OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("limit", "Show only the newest N products (0 = all, with the filters and retired list)",
                OptionType.STRING, List.of(), "0"),
            new WidgetConfigOption("seeAllUrl", "Where the \"See all\" link goes (blank = no link)",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("seeAllLabel", "Text of the \"See all\" link", OptionType.STRING, List.of(),
                "See all in Brand kit"),
            new WidgetConfigOption("hostOnly",
                "Draw nothing; only answer \"Make it mine\" and \"Open yours\" from other widgets on the page (the Shop page)",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("catalogueUrl", "Where \"See the whole catalogue\" goes (empty: open it in the drawer)",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("ordersUrl", "Where \"See my orders\" goes after an order", OptionType.STRING,
                List.of(), "/live/orders"),
            new WidgetConfigOption("homeUrl",
                "Where \"Done, show it on Home\" goes when this page has no shelf (the product is highlighted there)",
                OptionType.STRING, List.of(), "/live/home"));
    }
}
