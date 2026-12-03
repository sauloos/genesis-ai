package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The client's brand at a glance: logo, tagline, colours and fonts, each with a copy button.
 * Reads {@code GET /api/client/brand-snapshot}, served by this module's own controller.
 */
@Component
public class BrandSnapshotWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "brandSnapshot";
    }

    @Override
    public String displayName() {
        return "Brand snapshot";
    }

    @Override
    public String description() {
        return "The signed-in client's logo, tagline, colours and fonts, with copy buttons.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("heading", "Heading", OptionType.STRING, List.of(), "Your brand"),
            new WidgetConfigOption("showFonts", "Show fonts", OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("showCopy", "Show copy buttons", OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("compact", "One row: name, colour swatches and a link to the Brand kit",
                OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("kitUrl", "Where the compact row's \"Brand kit\" link goes", OptionType.STRING,
                List.of(), ""),
            new WidgetConfigOption("welcome", "Welcome line on first visit (when ?welcome=1 is in the URL)",
                OptionType.BOOLEAN, List.of(), "false"));
    }
}
