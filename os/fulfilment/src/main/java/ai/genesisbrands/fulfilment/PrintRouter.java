package ai.genesisbrands.fulfilment;

import ai.genesisbrands.platform.print.PrintPartner;

import ai.genesisbrands.platform.print.PartnerOrder;

import java.util.List;

/**
 * Picks the {@link PrintPartner} for an order line from the {@link PartnerRoute} rules and the
 * partner beans present in the app (each under {@code os/print-partners/<id>}). Stream R builds it.
 */
public interface PrintRouter {

    /**
     * The partners to try for a template shipped to a country, best first. Only configured
     * partners that {@link PrintPartner#supports(String, String)} the template's SKU are returned.
     *
     * @param template the template being printed
     * @param country  ISO alpha-2 ship-to country
     * @return the candidates in order; empty when none can make it
     */
    List<PrintPartner> candidates(PrintTemplate template, String country);

    /**
     * The first candidate, or an exception when there is none.
     *
     * @throws IllegalStateException when no partner can make the template for that country
     */
    default PrintPartner route(PrintTemplate template, String country) {
        return candidates(template, country).stream().findFirst()
            .orElseThrow(() -> new IllegalStateException("No print partner for this product and country"));
    }

    /**
     * Like {@link #candidates(PrintTemplate, String)}, but for partners reached only by the
     * capability fallback (no admin rule names them), ranks by the partner's quoted cost for
     * {@code sample}, then lead time. A null sample ranks by partner id.
     */
    default List<PrintPartner> candidates(PrintTemplate template, String country, PartnerOrder sample) {
        return candidates(template, country);
    }
}
