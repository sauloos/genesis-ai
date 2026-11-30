package ai.genesisbrands.widget.accountstatus;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Shows the signed-in client's subscription tier, quota usage for the current window
 * (weekly Consultant rounds, monthly improvement runs and social assets) and an upgrade
 * CTA when they are nearing limits or on a lower tier.
 */
@Component
public class AccountStatusWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "accountStatus";
    }

    @Override
    public String displayName() {
        return "Account status";
    }

    @Override
    public String description() {
        return "Shows the client's subscription tier and quota usage (Consultant rounds, improvement runs, social assets) with upgrade prompts.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("heading", "Heading", OptionType.STRING, List.of(), "Your plan"),
            new WidgetConfigOption("upgradeUrl", "Upgrade URL", OptionType.STRING, List.of(), "/live/subscribe")
        );
    }
}
