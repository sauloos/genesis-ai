package ai.genesisbrands.fulfilment.pricing;

import java.util.Optional;

/**
 * Optional port: the subscription tier key (e.g. {@code growth}, {@code pro}) of a client, read
 * server-side. {@link PricingServiceImpl} applies the matching TIER {@code PricingRule} discount to
 * the product. With no bean, no tier discount is applied. Core never learns how tiers are held.
 */
public interface ClientTierResolver {

    /** The client's current tier key, or empty when they have none. */
    Optional<String> tierKey(String clientRef);
}
