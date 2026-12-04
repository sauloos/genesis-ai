package ai.genesisbrands.widget.brandname;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetDescriptor;
import ai.genesisbrands.platform.WidgetOutcome;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The client's name in its forms (brand name, with descriptor, full name, legal name) and the
 * descriptor options the Copy agent proposed, with its recommendation. Choosing one remakes the
 * brand book and logo family. Backed by BrandNameController.
 */
@Component
public class BrandNameWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "brandName";
    }

    @Override
    public String displayName() {
        return "Brand name";
    }

    @Override
    public String description() {
        return "Shows the brand's name forms and lets the client choose the words that say what they do.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("heading", "Heading", WidgetConfigOption.OptionType.STRING, null, "Your name"),
            new WidgetConfigOption("allowCustom", "Let the client type their own words",
                WidgetConfigOption.OptionType.BOOLEAN, null, "true"),
            new WidgetConfigOption("accountUrl", "Where the legal name is edited",
                WidgetConfigOption.OptionType.STRING, null, "/live/account"),
            new WidgetConfigOption("hideWhenEmpty", "Hide until the brand is ready",
                WidgetConfigOption.OptionType.BOOLEAN, null, "false"));
    }

    @Override
    public List<WidgetOutcome> outcomes() {
        return List.of(WidgetOutcome.DEFAULT);
    }
}
