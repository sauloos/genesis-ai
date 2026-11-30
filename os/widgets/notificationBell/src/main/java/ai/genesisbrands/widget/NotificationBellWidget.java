package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetDescriptor;
import ai.genesisbrands.platform.WidgetConfigOption;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * A floating notification bell for signed-in clients. Polls {@code /api/client/workspace}
 * and shows a badge when any item was updated since the client last opened the panel.
 * No config options, no outcomes — purely informational chrome.
 */
@Component
public class NotificationBellWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "notificationBell";
    }

    @Override
    public String displayName() {
        return "Notification bell";
    }

    @Override
    public String description() {
        return "Floating bell that badges when engagements complete or workspace items change.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("placement", "Placement (inline sits in the header slot)",
                WidgetConfigOption.OptionType.SELECT, List.of("floating", "inline"), "floating"),
            new WidgetConfigOption("inboxUrl", "Inbox page", WidgetConfigOption.OptionType.STRING,
                List.of(), "/live/dashboard?inbox=1"));
    }
}
