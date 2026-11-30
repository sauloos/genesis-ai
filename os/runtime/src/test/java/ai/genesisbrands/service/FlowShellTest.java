package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowShellWidget;
import ai.genesisbrands.model.PageWidget;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FlowShellTest {

    private FlowShellWidget shell(String id, String slot, int order) {
        FlowShellWidget w = new FlowShellWidget();
        w.setId(id);
        w.setSlotKey(slot);
        w.setOrderInSlot(order);
        w.setWidgetType("t-" + id);
        return w;
    }

    private PageWidget page(String id, String slot, int order) {
        PageWidget w = new PageWidget();
        w.setId(id);
        w.setSlotKey(slot);
        w.setOrderInSlot(order);
        w.setWidgetType("t-" + id);
        return w;
    }

    @Test
    void shellWidgetsComeFirstAndPageWidgetsAppendInTheSameSlot() {
        var out = FlowShell.merge(
            List.of(shell("s2", "header", 1), shell("s1", "header", 0), shell("n", "nav", 0)),
            List.of(page("p1", "header", 0), page("m", "main", 0)),
            "APP_SHELL", false);

        var header = out.stream().filter(e -> e.slotKey().equals("header")).toList();
        assertThat(header).extracting(FlowShell.Entry::id).containsExactly("s1", "s2", "p1");
        assertThat(header).extracting(FlowShell.Entry::orderInSlot).containsExactly(0, 1, 2);
        assertThat(out).extracting(FlowShell.Entry::id).contains("n", "m");
    }

    @Test
    void hideShellKeepsOnlyThePageWidgets() {
        var out = FlowShell.merge(List.of(shell("s", "header", 0)), List.of(page("p", "main", 0)), "APP_SHELL", true);
        assertThat(out).extracting(FlowShell.Entry::id).containsExactly("p");
    }

    @Test
    void slotsTheLayoutLacksAreDroppedButHeaderIsAlwaysKept() {
        var out = FlowShell.merge(
            List.of(shell("h", "header", 0), shell("n", "nav", 0), shell("a", "aside", 0)),
            List.of(page("p", "main", 0)), "SINGLE_COLUMN", false);
        assertThat(out).extracting(FlowShell.Entry::id).containsExactly("h", "p");
    }

    @Test
    void shellMayNotPlaceWidgetsInMain() {
        var out = FlowShell.merge(List.of(shell("x", "main", 0)), List.of(), "APP_SHELL", false);
        assertThat(out).isEmpty();
    }

    @Test
    void noShellIsANoOp() {
        var out = FlowShell.merge(List.of(), List.of(page("p", "main", 0)), "APP_SHELL", false);
        assertThat(out).extracting(FlowShell.Entry::id).containsExactly("p");
    }
}
