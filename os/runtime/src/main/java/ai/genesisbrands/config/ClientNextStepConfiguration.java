package ai.genesisbrands.config;

import ai.genesisbrands.controller.ClientNextStepController;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientDecisionService;
import ai.genesisbrands.service.ClientNextStepProvider;
import ai.genesisbrands.service.ClientNextStepService;
import ai.genesisbrands.service.PendingDecisionsNextStepProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/** Registers the next-steps service and controller; zero tenant providers is fine. */
@Configuration
public class ClientNextStepConfiguration {

    @Bean
    public PendingDecisionsNextStepProvider pendingDecisionsNextStepProvider(ObjectProvider<ClientDecisionService> decisions) {
        return new PendingDecisionsNextStepProvider(decisions);
    }

    @Bean
    public ClientNextStepService clientNextStepService(List<ClientNextStepProvider> providers) {
        return new ClientNextStepService(providers);
    }

    @Bean
    public ClientNextStepController clientNextStepController(ClientNextStepService service, ClientAuthHelper clientAuthHelper) {
        return new ClientNextStepController(service, clientAuthHelper);
    }
}
