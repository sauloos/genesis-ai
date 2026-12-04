package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.platform.print.PrintPartner;

import java.util.Map;
import java.util.Optional;

/**
 * Port: print files built for one partner from the asset's own finished file, for a template
 * that needs more than the file as it is (a book: a wraparound cover sized for its page count,
 * plus the inside pages). Empty for every other template, which prints from {@link PrintFileLinks}.
 * The render slice supplies the implementation; the work itself is done by the
 * {@code PrintReadyPreparer} bean of the module that makes the asset kind.
 */
public interface PreparedPrintFiles {

    /**
     * The files for this partner, or empty when the template prints the file as it is.
     *
     * @throws IllegalArgumentException when the file cannot be made into this product
     */
    Optional<Files> prepare(ClientResource resource, PrintTemplate template, PrintPartner partner, String sku);

    /**
     * Checks, before the client goes further, that the asset can be made into this product (with
     * the template's own cover figures). Does nothing for a template that prints the file as it is.
     *
     * @throws IllegalArgumentException in the client's words when it cannot
     */
    default void check(String clientRef, String assetId, PrintTemplate template) {}

    /** Signed links by partner print area (cover first), and the inside page count. */
    record Files(Map<String, String> links, int pageCount) {}
}
