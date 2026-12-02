package ai.genesisbrands.service.compare;

import ai.genesisbrands.model.Product;
import ai.genesisbrands.model.ProductOption;

import java.util.List;
import java.util.Map;

/**
 * Extension point: rows for the side-by-side comparison of a product's options (the productOptions
 * widget's compare layout, {@code GET /api/public/products/{id}/compare}). Every module says what it
 * knows about an option's grant key: core the quotas a package's first days or a plan give,
 * fulfilment the ready-to-order designs, free items and print credit, the tenant what a package
 * unlocks in its own product. Beans are auto-collected; a new contributor needs no wiring.
 *
 * <p>Rows are derived from live data per request, never typed into option copy, so the table stays
 * true when an admin edits a tier, a kit or a price.
 */
public interface ProductCompareContributor {

    /** Rows for these options. Return an empty list when nothing applies. */
    List<Group> rows(Context context);

    /**
     * What is being compared. {@code options} are the product's active options; a synthetic column
     * with id {@link #NONE} ("no plan") is asked for when {@code includeNone} is true.
     */
    record Context(Product product, List<ProductOption> options, boolean includeNone, String clientUserId) {}

    /** Column id of the synthetic "without this product" column (e.g. No plan). */
    String NONE = "none";

    /**
     * A group of rows. Groups with the same {@code key} from several contributors are merged;
     * groups sort by {@code order}, rows inside by their own {@code order}.
     *
     * @param tone {@code keep} (lasts) or {@code period} (ends after the first days)
     */
    record Group(String key, String label, String note, String tone, int order, List<Row> rows) {}

    /** One row: a cell per option id (missing = nothing for that option). */
    record Row(String key, String label, String hint, int order, Map<String, Cell> cells) {}

    /**
     * One cell. {@code value} is a number when the row can be compared (the widget shows the
     * change against a baseline column); {@code unit} is {@code money} for cents, else a count.
     */
    record Cell(String text, String sub, Double value, String unit) {
        public static Cell text(String text) { return new Cell(text, null, null, null); }
        public static Cell count(String text, double value) { return new Cell(text, null, value, null); }
    }

    /** Standard group keys, so contributors land their rows together. */
    String GROUP_KEEP = "keep";
    String GROUP_FIRST_DAYS = "first-days";
    String GROUP_PLAN = "plan";
}
