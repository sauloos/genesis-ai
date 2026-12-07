package ai.genesisbrands.fulfilment;

import java.util.Collection;
import java.util.Optional;

/**
 * Tenant SPI: which of the given sector keys fits a client, read server-side from the tenant's
 * own data (never from a request). Core asks it to put a client's own sector's product photos
 * first. Optional: with no bean, no client has a sector and only general photos show.
 */
public interface ClientSector {

    /**
     * The key in {@code keys} that fits the client best, or empty when none does.
     *
     * @param clientRef the client
     * @param keys      the sector keys in play (lower case), in priority order for ties
     */
    Optional<String> sectorOf(String clientRef, Collection<String> keys);

    /** The fallback when no tenant bean exists. */
    ClientSector NONE = (clientRef, keys) -> Optional.empty();
}
