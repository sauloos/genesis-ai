package ai.genesisbrands.service;

import ai.genesisbrands.model.QuestionnaireQuestion;

/**
 * Extension point: the "Need a hand?" help for one questionnaire question. The platform owns the
 * mechanics (the widget's drawer, the endpoint); a tenant may replace the content, for example with
 * its own wording or examples. The default implementation, {@link DefaultQuestionHelpProvider},
 * serves the question's own help text plus an optional example.
 *
 * <p>Help is the same for every visitor and sees no client data, because it is served to people who
 * have not signed in. It never edits an answer.
 */
public interface QuestionHelpProvider {

    QuestionHelp helpFor(QuestionnaireQuestion question);
}
