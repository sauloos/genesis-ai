package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The resource studio: set up a design on a print template (options), look at the proof, see one
 * price, approve the proof, choose a shipping address and order. Backed by
 * {@code /api/client/resources} (os/fulfilment). It opens from config, from the bus topic
 * {@code template.picked}, or inside the asset drawer through {@code ctx.mountWidget}.
 * Core, because every tenant that adopts fulfilment wants it.
 */
@Component
public class ResourceStudioWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "resourceStudio";
    }

    @Override
    public String displayName() {
        return "Resource studio";
    }

    @Override
    public String description() {
        return "Set up a design for print: options, proof, price, proof approval, shipping address and order.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("assetId", "Asset to print (with the template; otherwise waits for a template pick)",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("templateId", "Template to put the asset on", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("resourceId", "Open an existing resource instead", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("title", "Heading", OptionType.STRING, List.of(), "Print this design"),
            new WidgetConfigOption("listenForPick", "Open when a template is picked on the page (bus template.picked)",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("ordersUrl", "Where 'See my orders' goes after an order", OptionType.STRING,
                List.of(), "/live/orders"),
            new WidgetConfigOption("stepper",
                "Show the flow as four steps (Pick, Preview, Options, Order) with a sticky price and action bar; set by drawers",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("startStep",
                "With stepper: the step it opens on (pick, preview, options or order); a drawer that already showed the product opens at options",
                OptionType.SELECT, List.of("pick", "preview", "options", "order"), "preview"),
            new WidgetConfigOption("orderOnly",
                "Only the order step (size, quantity with a live price, shipping, Order) for a product that was already designed and approved",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("editDesign",
                "With orderOnly: show an 'Edit design' link that emits bus resource.editDesign {resourceId}",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("photos",
                "With orderOnly: the product's photo URLs (a list); a photo URL with colour= follows the colour the buyer picks",
                OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("basket",
                "With orderOnly: 'Add to basket' is the main button and the single-product order is 'Buy now' (off: one Order button)",
                OptionType.BOOLEAN, List.of(), "true"));
    }
}
