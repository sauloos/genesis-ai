package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The client's saved shipping addresses (add, edit, delete, choose the default). Reads
 * {@code /api/client/shipping-addresses} (os/fulfilment). Designed for the account page; the
 * resource studio uses the same endpoints for its own address step.
 */
@Component
public class ShippingAddressesWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "shippingAddresses";
    }

    @Override
    public String displayName() {
        return "Shipping addresses";
    }

    @Override
    public String description() {
        return "Manage the saved addresses print orders ship to.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("title", "Heading", OptionType.STRING, List.of(), "Shipping addresses"),
            new WidgetConfigOption("selectable", "Show a 'Ship here' button that emits bus address.picked (used by the studio)",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("defaultCountry", "Country pre-filled on a new address (2 letters)",
                OptionType.STRING, List.of(), "US"));
    }
}
