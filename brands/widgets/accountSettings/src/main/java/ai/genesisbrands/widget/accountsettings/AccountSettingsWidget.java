package ai.genesisbrands.widget.accountsettings;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import ai.genesisbrands.platform.WidgetOutcome;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Full account settings page widget with five tabs, opened with ?tab=: Profile (name/email edit),
 * Security (change password), Subscription (plan info + upgrade CTA), Support (FAQ + contact).
 * Calls /api/client/account/* in brands/app.
 */
@Component
public class AccountSettingsWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "accountSettings";
    }

    @Override
    public String displayName() {
        return "Account Settings";
    }

    @Override
    public String description() {
        return "Four-tab account settings page: profile, security, subscription and support. Calls /api/client/account/*.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("supportEmail", "Support email", OptionType.STRING, List.of(), "support@genesisbrands.ai")
        );
    }

    @Override
    public List<WidgetOutcome> outcomes() {
        return List.of();
    }
}
