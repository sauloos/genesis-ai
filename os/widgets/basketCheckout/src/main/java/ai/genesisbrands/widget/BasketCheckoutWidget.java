package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The checkout page for the client's basket: where to deliver, delivery per parcel, how it is paid,
 * an order summary and one "Pay and place order" button; then the confirmation with each parcel's
 * progress. Backed by {@code /api/client/basket/checkout/**}. Addresses come from the
 * shippingAddresses widget's API, and adding one mounts that widget in the drawer.
 */
@Component
public class BasketCheckoutWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "basketCheckout";
    }

    @Override
    public String displayName() {
        return "Basket checkout";
    }

    @Override
    public String description() {
        return "Checkout for the basket: delivery address, delivery per parcel, payment, order summary and confirmation.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("ordersUrl", "Where \"See it in Orders\" goes", OptionType.STRING,
                List.of(), "/live/orders"),
            new WidgetConfigOption("productsUrl", "Where \"Back to My products\" goes", OptionType.STRING,
                List.of(), "/live/home"),
            new WidgetConfigOption("basketUrl", "Where an empty checkout sends the client", OptionType.STRING,
                List.of(), "/live/home"));
    }
}
