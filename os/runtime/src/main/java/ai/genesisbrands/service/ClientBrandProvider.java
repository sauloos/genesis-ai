package ai.genesisbrands.service;

import java.util.Optional;

/**
 * Extension point: what a client's brand is. The platform owns the mechanics (theme variants,
 * the stylesheet endpoint); the tenant owns where the brand comes from (for Genesis Brands, the
 * client's chosen direction). Core never reads a tenant model.
 */
public interface ClientBrandProvider {

    /** The brand for this client, or empty when the client has none yet. Derived server-side per call. */
    Optional<ClientBrand> brandFor(String clientUserId);
}
