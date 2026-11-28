package ai.genesisbrands.service;

import ai.genesisbrands.quota.QuotaUsageService;
import org.springframework.stereotype.Service;

/**
 * Tenant implementation of {@link ConsultantQuotaGuard}.
 * Delegates to {@link AbilityEntitlements} and increments the usage counter on pass.
 */
@Service
public class AbilityEntitlementsQuotaGuard implements ConsultantQuotaGuard {

    private final AbilityEntitlements entitlements;
    private final QuotaUsageService usage;

    public AbilityEntitlementsQuotaGuard(AbilityEntitlements entitlements, QuotaUsageService usage) {
        this.entitlements = entitlements;
        this.usage = usage;
    }

    @Override
    public void requireRound(String clientUserId) {
        entitlements.requireConsultantRound(clientUserId);
        // Increment AFTER the check passes so a rejected call does not count.
        usage.increment(clientUserId, QuotaUsageService.CONSULTANT_ROUND, QuotaUsageService.WindowType.WEEKLY);
    }
}
