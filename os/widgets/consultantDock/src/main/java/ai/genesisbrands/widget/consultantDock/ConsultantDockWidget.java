package ai.genesisbrands.widget.consultantDock;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Puts the customer Consultant chat one click away on any page. It answers the app header's
 * 'consultant.available' / 'consultant.open' bus topics and opens the Consultant's own live view
 * (with any tenant extension) in the host drawer. Place it in the header slot after appHeader.
 */
@Component
public class ConsultantDockWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "consultantDock";
    }

    @Override
    public String displayName() {
        return "Consultant dock";
    }

    @Override
    public String description() {
        return "Opens the Consultant chat in a side drawer from the app header's Ask button, a floating button or a keyboard shortcut. Shows nothing when the Consultant is not available to customers.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("title", "Drawer title", OptionType.STRING, null, "Your consultant"),
            new WidgetConfigOption("showLauncher", "Show a floating Ask button, bottom right", OptionType.BOOLEAN, null, "false"),
            new WidgetConfigOption("shortcut", "Keyboard shortcut that opens the chat, for example \"k\" for Ctrl or Cmd plus K (empty for none)",
                OptionType.STRING, null, "")
        );
    }
}
