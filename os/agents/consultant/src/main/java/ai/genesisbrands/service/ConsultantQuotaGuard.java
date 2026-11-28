package ai.genesisbrands.service;

/**
 * SPI: called by {@link ConsultantService} before each chat turn to enforce ability quotas.
 * Core owns the call; the tenant implements it (via {@code AbilityEntitlements}).
 * A no-op default is provided so genesis-os (which has no quota enforcement) needs no bean.
 */
public interface ConsultantQuotaGuard {

    ConsultantQuotaGuard NOOP = clientUserId -> {};

    /**
     * Throws {@code ResponseStatusException(429)} if the client has exhausted their
     * Consultant rounds. No-op when enforcement is disabled.
     */
    void requireRound(String clientUserId);
}
