package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The basket button for the app shell header: a basket icon with a count of the products waiting,
 * and a drawer with the lines grouped by parcel, quantity steppers, proof state, "Save for later"
 * and a Checkout button. Backed by {@code /api/client/basket}. Listens for and emits the bus topic
 * {@code basket.changed} {count}; answers {@code basket.open}.
 */
@Component
public class BasketWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "basket";
    }

    @Override
    public String displayName() {
        return "Basket";
    }

    @Override
    public String description() {
        return "Basket button with a count badge; opens a drawer with the client's products, proof state and a Checkout button.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("checkoutUrl", "Where the Checkout button goes", OptionType.STRING,
                List.of(), "/live/checkout"),
            new WidgetConfigOption("productsUrl",
                "The page that opens a product for \"Approve proof\" (adds ?open=<product id>)", OptionType.STRING,
                List.of(), "/live/home"));
    }
}
