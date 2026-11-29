package ai.genesisbrands.widget.accountmenu;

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
    public String description() {
        return "Floating account button (top-right) with slide-out drawer: settings, subscription, support and sign-out.";
    }
}
