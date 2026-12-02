package ai.genesisbrands.service;

import org.springframework.stereotype.Component;

/**
 * Genesis Brands' rule for the core {@link ConsultantAccessGuard}: the customer Consultant opens
 * only once the client has paid for a package (or holds a live plan). Before that the client sees
 * their directions but cannot chat, list conversations, or have the Consultant run agents.
 */
@Component
public class PurchasedConsultantAccess implements ConsultantAccessGuard {

    private final FreeRunGuard purchases;

    public PurchasedConsultantAccess(FreeRunGuard purchases) {
        this.purchases = purchases;
    }

    @Override
    public boolean allowed(String clientUserId) {
        return clientUserId != null && purchases.hasPaidPackage(clientUserId);
    }
}
