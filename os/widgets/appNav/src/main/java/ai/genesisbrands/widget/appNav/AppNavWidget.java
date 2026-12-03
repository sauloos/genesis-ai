package ai.genesisbrands.widget.appNav;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Side navigation on desktop, bottom tab bar on phones (the APP_SHELL nav slot). Items are plain
 * links; the current one is marked. A badge key can show a live count.
 */
@Component
public class AppNavWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "appNav";
    }

    @Override
    public String displayName() {
        return "App navigation";
    }

    @Override
    public String description() {
        return "Main navigation for the app shell: a side list on desktop, a bottom tab bar on phones. Place it in the nav slot.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("items",
                "Items as JSON: [{\"label\",\"href\",\"icon\" (home|files|bag|box|inbox|team|gear|spark),\"badge\" (decisions)}]. Empty uses the defaults: Home, Brand kit, Shop, Orders, Inbox, Your team, Settings.",
                OptionType.STRING, null, "")
        );
    }
}
