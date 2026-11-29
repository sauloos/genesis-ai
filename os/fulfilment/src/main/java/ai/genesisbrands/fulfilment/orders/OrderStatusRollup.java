package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.platform.print.PartnerStatus;

import java.util.List;

/** Pure status arithmetic: partner states onto line statuses, line statuses onto the order's. */
public final class OrderStatusRollup {

    private static final List<String> PROGRESS = List.of(
        PrintOrder.ORDERED, PrintOrder.SENT_TO_PARTNER, PrintOrder.IN_PRODUCTION, PrintOrder.SHIPPED, PrintOrder.DELIVERED);

    private OrderStatusRollup() {}

    /** The line status a partner state means, or null for FAILED (the line keeps its status; the failure is recorded). */
    public static String lineStatus(PartnerStatus.State state) {
        return switch (state) {
            case RECEIVED -> PrintOrder.SENT_TO_PARTNER;
            case IN_PRODUCTION -> PrintOrder.IN_PRODUCTION;
            case SHIPPED -> PrintOrder.SHIPPED;
            case DELIVERED -> PrintOrder.DELIVERED;
            case CANCELLED -> PrintOrder.CANCELLED;
            case FAILED -> null;
        };
    }

    /** True when a status is further along than another (never moves a line backwards on a late webhook). */
    public static boolean isAhead(String candidate, String current) {
        return PROGRESS.indexOf(candidate) > PROGRESS.indexOf(current);
    }

    /** The order status: the least advanced live line; {@code CANCELLED} when every line is cancelled. */
    public static String orderStatus(List<String> lineStatuses) {
        List<String> live = lineStatuses.stream().filter(s -> !PrintOrder.CANCELLED.equals(s)).toList();
        if (live.isEmpty()) return PrintOrder.CANCELLED;
        int min = live.stream().mapToInt(s -> Math.max(0, PROGRESS.indexOf(s))).min().getAsInt();
        return PROGRESS.get(min);
    }
}
