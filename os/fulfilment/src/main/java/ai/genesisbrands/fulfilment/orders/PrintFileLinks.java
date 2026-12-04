package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.ClientResource;
import ai.genesisbrands.fulfilment.PrintTemplate;

import java.util.Map;

/**
 * Port: public, expiring links to a resource's print-ready files, keyed by print area
 * ({@code front}, {@code back}, ...), which the partner fetches itself. The renderer slice
 * (stream E) supplies the implementation; until a bean exists, submission fails for lack of files.
 */
public interface PrintFileLinks {

    Map<String, String> linksFor(ClientResource resource, PrintTemplate template);

    /**
     * The links for one order line: its options (the {@code colour} picked at order) may change the
     * file, e.g. a light logo on a dark colour. By default the line's options make no difference.
     */
    default Map<String, String> linksFor(ClientResource resource, PrintTemplate template, Map<String, String> lineOptions) {
        return linksFor(resource, template);
    }
}
