package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import ai.genesisbrands.platform.WidgetConfigOption.OptionType;
import ai.genesisbrands.platform.WidgetDescriptor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Lets the signed-in visitor compare the variants of one of their work items (for Genesis
 * Brands, the three brand directions) and choose one. Reads the generic client workspace
 * ({@code GET /api/client/workspace}) and chooses through {@code POST
 * /api/client/workspace/{item}/variants/{key}/choose}, so it knows nothing about engagements.
 * Another widget may mount it with a {@code workItemId} in its config.
 */
@Component
public class VariantChooserWidget implements WidgetDescriptor {

    @Override
    public String widgetType() {
        return "variantChooser";
    }

    @Override
    public String displayName() {
        return "Variant chooser";
    }

    @Override
    public String description() {
        return "Compare the variants of a work item side by side and choose one. As a flow step it blocks the page "
            + "until one is chosen; inline it is a section that appears only while a choice is open.";
    }

    @Override
    public List<WidgetConfigOption> configOptions() {
        return List.of(
            new WidgetConfigOption("heading", "Heading", OptionType.STRING, List.of(), "Your brand directions are ready"),
            new WidgetConfigOption("intro", "Introduction", OptionType.STRING, List.of(),
                "Three ways to be you. Compare them, look inside, then choose the one that feels right."),
            // page: a flow step that blocks until chosen. inline: a section (e.g. on Home) shown only
            // while a choice is open, with "Decide later"; it also opens the chooser in the drawer
            // when another widget asks (bus 'direction.choose'). panel: inside that drawer.
            new WidgetConfigOption("mode", "Mode", OptionType.SELECT, List.of("page", "inline", "panel"), "page"),
            new WidgetConfigOption("panelTitle", "Drawer title", OptionType.STRING, List.of(), "Choose your direction"),
            new WidgetConfigOption("workItemId", "Work item id (optional)", OptionType.STRING, List.of(), ""),
            // inline/panel: where to go once a direction is chosen (a path on this site); blank reloads the page.
            new WidgetConfigOption("afterChooseUrl", "After choosing, go to (optional)", OptionType.STRING, List.of(), ""),
            // true: a done mark and "it took N minutes" above the cards, and the cards fade in once on
            // first view (never with prefers-reduced-motion).
            new WidgetConfigOption("reveal", "Reveal moment (done mark, time taken, staggered cards)", OptionType.BOOLEAN, List.of(), "false"),
            // true: a "Compare them side by side" link to the compare view.
            new WidgetConfigOption("compare", "Compare view link", OptionType.BOOLEAN, List.of(), "true"),
            // true: a "Decide later" button (outcome 'later'; inline mode folds the section instead).
            new WidgetConfigOption("allowLater", "Allow Decide later", OptionType.BOOLEAN, List.of(), "false"),
            // true: a variant that is not yet unlocked shows a "Preview" tag and watermark and no download link anywhere.
            new WidgetConfigOption("previewOnly", "Preview only until unlocked", OptionType.BOOLEAN, List.of(), "true"),
            // true: "Look inside" opens the in-page look-inside view (purpose, logo, colours, type, voice, in use).
            new WidgetConfigOption("lookInside", "Look-inside view", OptionType.BOOLEAN, List.of(), "true")
        );
    }
}
