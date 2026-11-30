package ai.genesisbrands.service;

import ai.genesisbrands.fulfilment.DesignAllowance;
import ai.genesisbrands.quota.QuotaUsageService;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

/**
 * Designing a catalogue product uses one of the client's monthly assets ({@code social.asset}),
 * the same quota as their other generated assets. Enforced only when quotas are enforced; the use
 * is counted either way, so the client and admins see it.
 */
@Component
public class EntitlementDesignAllowance implements DesignAllowance {

    private final AbilityEntitlements entitlements;
    private final QuotaUsageService usage;

    public EntitlementDesignAllowance(AbilityEntitlements entitlements, QuotaUsageService usage) {
        this.entitlements = entitlements;
        this.usage = usage;
    }

    @Override
    public Optional<Allowance> allowance(String clientRef) {
        var status = entitlements.quotaStatus(clientRef);
        if (status.tierKey() == null) {
            return entitlements.isEnforced() ? Optional.of(new Allowance(0, 0, true)) : Optional.empty();
        }
        return Optional.of(new Allowance(Math.max(0, status.assetsRemaining()), status.assetsPerMonth(),
            entitlements.isEnforced()));
    }

    @Override
    public void consume(String clientRef) {
        try {
            entitlements.requireAsset(clientRef);
        } catch (ResponseStatusException e) {
            throw new IllegalStateException(e.getReason() == null ? "No designs left this month." : e.getReason());
        }
        usage.increment(clientRef, QuotaUsageService.SOCIAL_ASSET, QuotaUsageService.WindowType.MONTHLY);
    }
}
