package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/** A short list of what the signed-in client should do next, from GET /api/client/next-steps. */
@Component
public class NextStepsWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "nextSteps";
    }

    @Override
    public String displayName() {
        return "Next steps";
    }

    @Override
    public String description() {
        return "The few things the client should do next, most important first.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("heading", "Heading", WidgetConfigOption.OptionType.STRING, List.of(), "What's next"),
            new WidgetConfigOption("limit", "How many steps to show as cards", WidgetConfigOption.OptionType.STRING, List.of(), "3"),
            new WidgetConfigOption("more", "How many more ideas \"Show more\" reveals (0 hides it)", WidgetConfigOption.OptionType.STRING, List.of(), "3"));
    }
}
