package ai.genesisbrands.widget.journeyprogress;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import ai.genesisbrands.platform.WidgetOutcome;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Informational step indicator that shows the signed-in client where they are in their
 * brand journey: Discovery → Directions → Choose → Crafting → Delivered.
 * Derives the current step from {@code GET /api/client/workspace} (the core workspace SPI).
 */
@Component
public class JourneyProgressWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "journeyProgress";
    }

    @Override
    public String displayName() {
        return "Journey Progress";
    }

    @Override
    public String description() {
        return "Visual step indicator showing the client's current stage in the brand journey: Discovery, Directions, Choose, Crafting, Delivered.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("hideWhenDelivered", "Hide when delivered", OptionType.BOOLEAN, List.of(), "false")
        );
    }

    @Override
    public List<WidgetOutcome> outcomes() {
        return List.of();
    }
}
