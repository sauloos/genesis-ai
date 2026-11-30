package ai.genesisbrands.widget;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NextStepsWidgetTest {
    @Test
    void declaresTypeAndOptions() {
        NextStepsWidget w = new NextStepsWidget();
        assertEquals("nextSteps", w.widgetType());
        assertTrue(w.configOptions().stream().anyMatch(o -> o.key().equals("heading") && o.defaultValue().equals("What's next")));
        assertTrue(w.configOptions().stream().anyMatch(o -> o.key().equals("limit") && o.defaultValue().equals("3")));
    }
}
