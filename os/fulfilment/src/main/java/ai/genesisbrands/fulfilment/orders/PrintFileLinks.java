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
}
