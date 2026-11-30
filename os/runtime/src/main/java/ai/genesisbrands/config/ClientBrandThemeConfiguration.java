package ai.genesisbrands.config;

import ai.genesisbrands.controller.ClientBrandThemeController;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientBrandProvider;
import ai.genesisbrands.service.ThemeService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link ClientBrandThemeController} only when a tenant supplies a
 * {@link ClientBrandProvider} and {@code genesis.themes.client-variants.enabled} is true.
 * Same @Bean-method shape as {@link ClientWorkspaceConfiguration}.
 */
@Configuration
public class ClientBrandThemeConfiguration {

    @Bean
    @ConditionalOnBean(ClientBrandProvider.class)
    @ConditionalOnProperty(name = "genesis.themes.client-variants.enabled", havingValue = "true")
    public ClientBrandThemeController clientBrandThemeController(ThemeService themeService,
                                                                 ClientAuthHelper clientAuthHelper) {
        return new ClientBrandThemeController(themeService, clientAuthHelper);
    }

    /** The brand as JSON for chrome such as the app header; needs only a tenant provider. */
    @Bean
    @ConditionalOnBean(ClientBrandProvider.class)
    public ai.genesisbrands.controller.ClientBrandController clientBrandController(ClientBrandProvider provider,
                                                                                  ClientAuthHelper clientAuthHelper) {
        return new ai.genesisbrands.controller.ClientBrandController(provider, clientAuthHelper);
    }

    /** Lets the stylesheet's plain {@code <link>} through the X-Api-Key filter; the route checks the session itself. */
    @Bean
    public ai.genesisbrands.security.ApiKeyExemption clientBrandThemeExemption() {
        return path -> "/api/client/brand-theme.css".equals(path);
    }
}
