package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The client's print orders: status, tracking link, cancel while the order is still held, and
 * Reorder at today's price. Reads {@code /api/client/orders} (os/fulfilment); it never shows a
 * print partner. Refreshes on bus {@code order.placed}.
 */
@Component
public class OrdersWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "orders";
    }

    @Override
    public String displayName() {
        return "Orders";
    }

    @Override
    public String description() {
        return "List the client's print orders with status, tracking, cancel during the hold, and Reorder.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("title", "Heading", OptionType.STRING, List.of(), "Your orders"),
            new WidgetConfigOption("emptyText", "Text when there are no orders", OptionType.STRING, List.of(),
                "You have not ordered anything yet."),
            new WidgetConfigOption("showReorder", "Show the Reorder button", OptionType.BOOLEAN, List.of(), "true"));
    }
}
