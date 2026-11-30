package ai.genesisbrands.service;

import java.util.Optional;

/**
 * Describes one item from a client's own library so the customer Consultant can talk about it
 * ("Refine with Consultant" on a brand-kit asset). The chat sends only an opaque {@code assetRef};
 * the provider resolves it against {@code clientUserId}'s library, which the caller took from the
 * session, so a ref to someone else's item resolves to nothing. Core owns when the description is
 * attached (the turn's ephemeral context); the module that owns the library supplies what it says.
 * Several providers may be registered; the first non-empty answer wins.
 */
public interface ConsultantAssetContextProvider {

    /** A short plain-text description of the item, or empty when this client has no such item. */
    Optional<AssetContext> describe(String clientUserId, String assetRef);

    /** {@code label} is what the client sees on the chip; {@code text} goes to the model. */
    record AssetContext(String label, String text) {}
}
