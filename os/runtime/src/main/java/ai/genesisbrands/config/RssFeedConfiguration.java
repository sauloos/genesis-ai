package ai.genesisbrands.config;

import ai.genesisbrands.controller.RssFeedAdminController;
import ai.genesisbrands.platform.web.WebsiteReader;
import ai.genesisbrands.repository.RssFeedSourceRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.service.RssFeedPoller;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the RSS feed auto-ingestion beans explicitly so they are never picked up by
 * component scan via {@link ai.genesisbrands.platform.RegisteredByConfiguration}.
 */
@Configuration
public class RssFeedConfiguration {

    @Bean
    public WebsiteReader websiteReader() {
        return new WebsiteReader();
    }

    @Bean
    public RssFeedAdminController rssFeedAdminController(
            AdminAuthHelper adminAuth,
            AdminSessionService adminSession,
            RssFeedSourceRepository feedRepository,
            RssFeedPoller rssFeedPoller) {
        return new RssFeedAdminController(adminAuth, adminSession, feedRepository, rssFeedPoller);
    }
}
