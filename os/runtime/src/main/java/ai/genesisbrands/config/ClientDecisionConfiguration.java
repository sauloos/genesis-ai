package ai.genesisbrands.config;

import ai.genesisbrands.controller.ClientDecisionController;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientDecisionProvider;
import ai.genesisbrands.service.ClientDecisionService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Registers the decisions service and controller only when at least one module supplies a
 * {@link ClientDecisionProvider}. Same explicit-@Bean pattern as {@link ClientWorkspaceConfiguration}.
 */
@Configuration
public class ClientDecisionConfiguration {

    @Bean
    @ConditionalOnBean(ClientDecisionProvider.class)
    public ClientDecisionService clientDecisionService(List<ClientDecisionProvider> providers) {
        return new ClientDecisionService(providers);
    }

    @Bean
    @ConditionalOnBean(ClientDecisionProvider.class)
    public ClientDecisionController clientDecisionController(ClientDecisionService service, ClientAuthHelper clientAuthHelper) {
        return new ClientDecisionController(service, clientAuthHelper);
    }
}
