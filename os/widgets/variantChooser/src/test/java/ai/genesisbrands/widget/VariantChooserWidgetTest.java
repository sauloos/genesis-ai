package ai.genesisbrands.widget;

import ai.genesisbrands.platform.WidgetConfigOption;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every config key the widget reads must be declared, or the admin API rejects it. */
class VariantChooserWidgetTest {

    private final Map<String, WidgetConfigOption> options = new VariantChooserWidget().configOptions().stream()
        .collect(Collectors.toMap(WidgetConfigOption::key, o -> o));

    @Test
    void declaresTheJourneyOptionsAsBooleans() {
        for (String key : List.of("reveal", "compare", "allowLater", "previewOnly", "lookInside")) {
            assertTrue(options.containsKey(key), key);
            assertEquals(WidgetConfigOption.OptionType.BOOLEAN, options.get(key).type(), key);
        }
    }

    @Test
    void previewOnlyIsOnByDefaultAndTheRevealIsOptIn() {
        assertEquals("true", options.get("previewOnly").defaultValue());
        assertEquals("false", options.get("reveal").defaultValue());
    }

    @Test
    void keepsTheExistingOptions() {
        for (String key : List.of("heading", "intro", "mode", "panelTitle", "workItemId", "afterChooseUrl")) {
            assertTrue(options.containsKey(key), key);
        }
    }
}
