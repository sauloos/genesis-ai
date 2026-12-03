package ai.genesisbrands.widget.accountmenu;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * A floating account button (top-right of the page) that opens a slide-out drawer with
 * account options: settings, subscription, connections, support, and sign out.
 * Place on every authenticated client-facing page.
 */
@Component
public class AccountMenuWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "accountMenu";
    }

    @Override
    public String displayName() {
        return "Account Menu";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("supportEmail", "Support email", OptionType.STRING, List.of(), "support@genesisbrands.ai"),
            new WidgetConfigOption("placement", "Placement (inline sits in the header slot)",
                OptionType.SELECT, List.of("floating", "inline"), "floating"),
            new WidgetConfigOption("showEmailNotice", "Show \"Email not confirmed\" with a Resend link when the account is unconfirmed",
                OptionType.BOOLEAN, null, "true"),
            new WidgetConfigOption("items", "Drawer links, a JSON array of {label, href, icon} (empty: the default account links; [] for sign-out only)",
                OptionType.STRING, List.of(), "")
        );
    }

    @Override
    public String description() {
        return "Floating account button (top-right) with slide-out drawer: settings, subscription, support and sign-out.";
    }
}
