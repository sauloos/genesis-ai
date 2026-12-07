package ai.genesisbrands.fulfilment;

import java.util.List;

/**
 * Applies {@link StarterKit}s to clients: DIGITAL items become READY {@link ClientAsset}s and
 * DRAFT items become DRAFT {@link ClientResource}s with mockups. Stream K builds it and also
 * implements {@link StarterKitTrigger} so the tenant can call it on purchase.
 */
public interface StarterKitService {

    /**
     * The kits that apply to a package code (active kits whose {@code packageCodesJson} lists it).
     *
     * @param packageCode the purchased package/product code
     */
    List<StarterKit> kitsFor(String packageCode);

    /**
     * Applies a kit to a client. Idempotent: applying the same kit twice to the same client
     * creates nothing new. Items are filtered through {@link StarterKitSelector}.
     *
     * @param clientRef the client
     * @param kitId     the {@link StarterKit#getId()}
     * @return the asset and resource ids created (empty when already applied)
     */
    List<String> apply(String clientRef, String kitId);

    /**
     * Applies every active kit for a package to a client (stream P). Each kit is idempotent.
     *
     * @return the asset and resource ids created across all kits
     */
    List<String> applyForPackage(String clientRef, String packageCode);

    /**
     * Makes one delivered DIGITAL kit item again for a client (AI cost), e.g. after their account
     * name changed. The earlier asset is archived once the new one is made, so the Brand kit shows
     * one. Empty when the item is not a delivered DIGITAL item or the design fails.
     */
    default java.util.Optional<String> remakeItem(String clientRef, String kitId, String itemId) {
        return java.util.Optional.empty();
    }
}
