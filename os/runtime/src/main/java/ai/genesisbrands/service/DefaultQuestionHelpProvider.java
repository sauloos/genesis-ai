package ai.genesisbrands.service;

import ai.genesisbrands.model.QuestionnaireQuestion;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The platform's own help: the question's existing {@code helpText} as the explanation, and an
 * optional {@code example} string read from the question's {@code configJson}. No model call, so
 * it costs nothing and answers at once.
 */
public class DefaultQuestionHelpProvider implements QuestionHelpProvider {

    private final ObjectMapper objectMapper;

    public DefaultQuestionHelpProvider(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public QuestionHelp helpFor(QuestionnaireQuestion question) {
        String explanation = question.getHelpText();
        String example = null;
        String config = question.getConfigJson();
        if (config != null && !config.isBlank()) {
            try {
                JsonNode node = objectMapper.readTree(config).get("example");
                if (node != null && node.isTextual()) example = node.asText();
            } catch (Exception e) {
                // Config that is not JSON simply has no example.
            }
        }
        return new QuestionHelp(explanation, example);
    }
}
