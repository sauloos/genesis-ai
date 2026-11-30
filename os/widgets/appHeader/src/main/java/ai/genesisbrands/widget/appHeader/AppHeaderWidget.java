package ai.genesisbrands.widget.appHeader;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The app shell's header: the client's mark and business name on the left, an Ask button that
 * opens the Consultant. Meant for the header slot of the APP_SHELL layout; the notification bell
 * and account menu sit beside it as their own widgets (placement = inline).
 */
@Component
public class AppHeaderWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "appHeader";
    }

    @Override
    public String displayName() {
        return "App header";
    }

    @Override
    public String description() {
        return "Your client's logo and business name, with an Ask button that opens the Consultant. Place it first in the header slot.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("showAsk", "Show the Ask button", OptionType.BOOLEAN, null, "true"),
            new WidgetConfigOption("commandPalette", "Search and command palette on Cmd or Ctrl plus K",
                OptionType.BOOLEAN, null, "true"),
            new WidgetConfigOption("askUrl", "Where Ask goes when no chat is on the page (a path; empty hides the button)",
                OptionType.STRING, null, ""),
            new WidgetConfigOption("fallbackName", "Name to show when the client has no brand yet", OptionType.STRING, null, ""),
            new WidgetConfigOption("switcher", "Let a client with several brands switch between them from the name",
                OptionType.BOOLEAN, null, "true"),
            new WidgetConfigOption("newSpaceUrl", "Where \"Start a new brand\" goes (a path; empty hides it)",
                OptionType.STRING, null, "/live/get-started"),
            new WidgetConfigOption("newSpaceLabel", "Label for starting a new brand", OptionType.STRING, null, "Start a new brand")
        );
    }
}
