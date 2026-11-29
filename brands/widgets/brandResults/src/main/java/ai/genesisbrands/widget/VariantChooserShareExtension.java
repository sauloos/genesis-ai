package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetExtension;
import org.springframework.stereotype.Component;

/**
 * Extends the core {@code variantChooser} widget with a "Share" button on each
 * direction card. The share page is public and carries OG meta tags so a pasted
 * link unfurls on LinkedIn, Twitter/X, and other platforms.
 *
 * <p>The extension is Genesis Brands–specific (not every tenant needs share cards
 * for brand directions), so it lives here, not in os/widgets/variantChooser.
 */
@Component
public class VariantChooserShareExtension implements WidgetExtension {

    @Override
    public String widgetType() {
        return "variantChooser";
    }

    @Override
    public String module() {
        return "/widgets/variantChooser/ext/brands-share.js";
    }

    @Override
    public int order() {
        return 10;
    }
}
