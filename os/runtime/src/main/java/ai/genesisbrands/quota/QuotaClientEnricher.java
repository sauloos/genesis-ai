package ai.genesisbrands.quota;

import java.util.Optional;

/**
 * SPI: supplies per-client tier and limit information for the quota admin view.
 * Core owns the call; the tenant implements it (via AbilityEntitlements + ClientGrant).
 * When no bean is registered (genesis-os without a tenant layer), the usage view
 * shows raw counts but cannot display limits or tier keys.
 */
public interface QuotaClientEnricher {

    /**
     * Returns tier and limit info for the given client, or empty if the client
     * has no active tier (no grant, expired, etc.).
     */
    Optional<ClientTierInfo> tierInfoFor(String clientUserId);

    record ClientTierInfo(
            /** Most recent grant key, e.g. "package.basic" or "plan.growth". May be null. */
            String grantKey,
            /** Tier key resolved from the grant, e.g. "starter", "growth", "pro". */
            String tierKey,
            /** Max Consultant rounds per week for this tier. */
            int roundsPerWeek,
            /** Max improvement runs per month for this tier. */
            int runsPerMonth,
            /** Max social assets per month for this tier. */
            int assetsPerMonth
    ) {}
}
