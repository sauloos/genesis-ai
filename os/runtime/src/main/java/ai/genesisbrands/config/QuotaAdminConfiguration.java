package ai.genesisbrands.config;

import ai.genesisbrands.controller.QuotaAdminController;
import ai.genesisbrands.quota.QuotaClientEnricher;
import ai.genesisbrands.quota.QuotaProperties;
import ai.genesisbrands.quota.QuotaUsageRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the quota admin controller explicitly so it is never picked up by
 * component scan via {@link ai.genesisbrands.platform.RegisteredByConfiguration}.
 */
@Configuration
public class QuotaAdminConfiguration {

    @Bean
    public QuotaAdminController quotaAdminController(
            AdminAuthHelper adminAuth,
            AdminSessionService adminSession,
            QuotaProperties quotaProps,
            QuotaUsageRepository usageRepo,
            SubscriptionTierRepository tierRepo,
            ClientUserRepository clientUserRepo,
            ObjectProvider<QuotaClientEnricher> enricherProvider) {
        return new QuotaAdminController(
                adminAuth, adminSession, quotaProps,
                usageRepo, tierRepo, clientUserRepo, enricherProvider);
    }
}
