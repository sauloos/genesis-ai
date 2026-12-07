package ai.genesisbrands.fulfilment;

/**
 * Core port a tenant calls when a client is granted a package (after payment), so core can
 * apply the matching {@link StarterKit}s. Core implements it (stream K); the tenant injects it
 * as {@code Optional<StarterKitTrigger>} so an app without the implementation still starts.
 * Core never learns what a package means in tenant terms; it only matches package codes.
 */
public interface StarterKitTrigger {

    /**
     * A client now holds a package. Runs asynchronously; must not throw into the payment flow.
     *
     * @param clientRef   the client
     * @param packageCode the package/product code granted, e.g. {@code package.basic}
     */
    void packageGranted(String clientRef, String packageCode);

    /** Applies one kit to a client again, asynchronously: only missing or failed items are made. */
    default void applyKit(String clientRef, String kitId) {}

    /** Makes one kit item again for a client, asynchronously (see {@link StarterKitService#remakeItem}). */
    default void remakeKitItem(String clientRef, String kitId, String itemId) {}
}
