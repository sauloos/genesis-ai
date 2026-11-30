package ai.genesisbrands.platform.print;

import java.util.List;
import java.util.Map;

/**
 * One buyable variant of a partner product, usually one colour in one size, as the partner's
 * catalogue lists it ({@link PrintPartner#variants}). Partners give colour names, not hex codes:
 * the runtime keeps its own swatches.
 *
 * @param sku          the partner SKU to order this variant with (Gelato: its own productUid;
 *                     partners that select colour by option: the base product reference)
 * @param colourKey    the partner's own value for the colour, e.g. {@code white}, or null when
 *                     the product comes in one colour
 * @param colourLabel  the partner's name for the colour, e.g. "Heather Grey"
 * @param sizeKey      the partner's own value for the size, or null
 * @param sizeLabel    the partner's name for the size, e.g. "XL"
 * @param options      partner option values to send with the order line for this variant
 *                     (see {@link PartnerOrderLine#options()}); empty when the SKU says it all
 * @param countries    ISO alpha-2 countries the partner makes and ships it to; empty = unknown
 */
public record PartnerVariant(
    String sku,
    String colourKey,
    String colourLabel,
    String sizeKey,
    String sizeLabel,
    Map<String, String> options,
    List<String> countries
) {
    public PartnerVariant {
        options = options == null ? Map.of() : Map.copyOf(options);
        countries = countries == null ? List.of() : List.copyOf(countries);
    }
}
