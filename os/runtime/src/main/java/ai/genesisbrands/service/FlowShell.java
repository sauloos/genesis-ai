package ai.genesisbrands.service;

import ai.genesisbrands.model.FlowShellWidget;
import ai.genesisbrands.model.PageWidget;
import ai.genesisbrands.platform.PageLayout;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Flow-level shell: widgets in the slots header, nav and aside that belong to a PageFlow, merged
 * into each page it renders.
 *
 * <p>Rule: per slot, shell widgets come first (by their order), then the page's own widgets are
 * appended after them. The merged list is renumbered 0..n per slot. A shell widget is dropped when
 * the page's layout has no such slot ('header' is always valid, it is the reserved full-width
 * slot). A page with {@code hideShell} gets none of them.
 */
public final class FlowShell {

    /** The only slots a flow shell may use. */
    public static final Set<String> SLOTS = Set.of("header", "nav", "aside");

    private FlowShell() {}

    /** A merged widget before it is turned into a view. */
    public record Entry(String id, String slotKey, int orderInSlot, String widgetType, String configJson) {}

    public static List<Entry> merge(List<FlowShellWidget> shell, List<PageWidget> page, String layoutKey, boolean hideShell) {
        Set<String> pageSlots = layoutSlots(layoutKey);
        List<FlowShellWidget> usable = (hideShell || shell == null) ? List.of() : shell.stream()
            .filter(w -> SLOTS.contains(w.getSlotKey()))
            .filter(w -> PageWidgetService.RESERVED_HEADER_SLOT.equals(w.getSlotKey()) || pageSlots.contains(w.getSlotKey()))
            .sorted(Comparator.comparingInt(FlowShellWidget::getOrderInSlot))
            .toList();
        List<PageWidget> own = page == null ? List.of() : page.stream()
            .sorted(Comparator.comparingInt(PageWidget::getOrderInSlot)).toList();

        List<Entry> out = new ArrayList<>();
        Map<String, Integer> next = new HashMap<>();
        for (FlowShellWidget w : usable) {
            out.add(new Entry(w.getId(), w.getSlotKey(), next.merge(w.getSlotKey(), 1, Integer::sum) - 1,
                w.getWidgetType(), w.getConfigJson()));
        }
        for (PageWidget w : own) {
            out.add(new Entry(w.getId(), w.getSlotKey(), next.merge(w.getSlotKey(), 1, Integer::sum) - 1,
                w.getWidgetType(), w.getConfigJson()));
        }
        return out;
    }

    private static Set<String> layoutSlots(String layoutKey) {
        PageLayout layout = PageLayout.byId(layoutKey);
        if (layout == null) return Set.of();
        return layout.slots().stream().map(PageLayout.Slot::key).collect(Collectors.toSet());
    }
}
