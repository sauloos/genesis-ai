package ai.genesisbrands.config;

import ai.genesisbrands.service.DefaultQuestionHelpProvider;
import ai.genesisbrands.service.QuestionHelpProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers the default {@link QuestionHelpProvider} unless a tenant supplies its own. */
@Configuration
public class QuestionHelpConfiguration {

    @Bean
    @ConditionalOnMissingBean(QuestionHelpProvider.class)
    public QuestionHelpProvider defaultQuestionHelpProvider(ObjectMapper objectMapper) {
        return new DefaultQuestionHelpProvider(objectMapper);
    }
}
