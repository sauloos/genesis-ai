package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Given a target URL, immediately redirects — lets a trivial PageFlow (e.g. "/") just
 * forward to another PageFlow's slug (e.g. "/login") without duplicating pages.
 */
@Component
public class RedirectWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "redirect";
    }

    @Override
    public String displayName() {
        return "Redirect";
    }

    @Override
    public String description() {
        return "Immediately redirects the visitor to a target URL.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("targetUrl", "Target URL", OptionType.STRING, List.of(), ""),
            // With a heading or message the widget shows a success card (a tick, the text and a Go now
            // button) and redirects after delaySeconds, instead of forwarding at once.
            new WidgetConfigOption("heading", "Success heading (optional, shows a success card)", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("message", "Success message (optional)", OptionType.STRING, List.of(), ""),
            new WidgetConfigOption("buttonLabel", "Go-now button label (success card)", OptionType.STRING, List.of(), "Continue"),
            new WidgetConfigOption("delaySeconds", "Seconds before redirecting (success card)", OptionType.STRING, List.of(), "4")
        );
    }
}
