package ai.genesisbrands.fulfilment;

import java.util.List;

/**
 * Tenant SPI that narrows a kit's items to the ones that fit a client (by sector, by the
 * client's chosen direction, by what they already hold). Optional: with no bean, every item of
 * the kit applies. The tenant reads its own data server-side; core passes only {@code clientRef}.
 */
public interface StarterKitSelector {

    /**
     * Returns the items to apply, in order. Must return a subset of {@code items}.
     *
     * @param clientRef the client
     * @param kit       the kit being applied
     * @param items     the kit's items, by {@code sortOrder}
     */
    List<StarterKitItem> select(String clientRef, StarterKit kit, List<StarterKitItem> items);

    /** The fallback when no tenant bean exists: every item. */
    StarterKitSelector ALL = (clientRef, kit, items) -> items;
}
