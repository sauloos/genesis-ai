package ai.genesisbrands.config;

import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminLoginController;
import ai.genesisbrands.security.AdminSessionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link AdminLoginController} explicitly so the class is never picked up by
 * component scan (it carries {@link ai.genesisbrands.platform.RegisteredByConfiguration}).
 */
@Configuration
public class AdminLoginConfiguration {

    @Bean
    public AdminLoginController adminLoginController(
        AdminAuthHelper adminAuth,
        AdminSessionService adminSession
    ) {
        return new AdminLoginController(adminAuth, adminSession);
    }
}
