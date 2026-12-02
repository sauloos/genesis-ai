package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Live progress of a client's work item while it is being made (for Genesis Brands, the three brand
 * directions): the step list, a per-direction grid, a "longer than usual" notice, and a customer-safe
 * failure state with a contact link and no retry. Reads the generic client workspace
 * ({@code GET /api/client/workspace}, {@code progress} on the item), so it knows nothing about
 * engagements. Emits bus {@code work.done} once everything is ready and {@code work.failed} on failure.
 */
@Component
public class WorkProgressWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "workProgress";
    }

    @Override
    public String displayName() {
        return "Work progress";
    }

    @Override
    public String description() {
        return "Live step-by-step progress of a work item being made, with a read-back of the client's own answers. "
            + "Announces on the bus when all of it is ready.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("workItemId", "Work item id (optional, default the newest in progress)", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("leaveUrl", "Leave-the-page link", OptionType.STRING, List.of(), "/live/home"),
            new WidgetConfigOption("showReadBack", "Show what we read back from your answers", OptionType.BOOLEAN, List.of(), "true"),
            new WidgetConfigOption("pollSeconds", "Poll every (seconds)", OptionType.STRING, List.of(), "5"),
            new WidgetConfigOption("compact", "Compact (for Home)", OptionType.BOOLEAN, List.of(), "false"),
            new WidgetConfigOption("supportUrl", "Contact us link", OptionType.STRING, List.of(), "/live/account?tab=support")
        );
    }
}
