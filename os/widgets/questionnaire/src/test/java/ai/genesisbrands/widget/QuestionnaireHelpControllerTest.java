package ai.genesisbrands.widget;

import ai.genesisbrands.model.Questionnaire;
import ai.genesisbrands.model.QuestionnaireQuestion;
import ai.genesisbrands.repository.QuestionnaireQuestionRepository;
import ai.genesisbrands.repository.QuestionnaireRepository;
import ai.genesisbrands.service.DefaultQuestionHelpProvider;
import ai.genesisbrands.service.QuestionHelp;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class QuestionnaireHelpControllerTest {

    @Mock private QuestionnaireQuestionRepository questions;
    @Mock private QuestionnaireRepository questionnaires;
    private QuestionnaireHelpController controller;

    @BeforeEach
    void setUp() {
        controller = new QuestionnaireHelpController(questions, questionnaires,
            new DefaultQuestionHelpProvider(new ObjectMapper()));
    }

    private QuestionnaireQuestion question(String help, String config) {
        QuestionnaireQuestion q = new QuestionnaireQuestion();
        q.setId("q1");
        q.setQuestionnaireId("qn1");
        q.setHelpText(help);
        q.setConfigJson(config);
        return q;
    }

    private void questionnaire(Questionnaire.Status status) {
        Questionnaire qn = new Questionnaire();
        qn.setStatus(status);
        when(questionnaires.findById("qn1")).thenReturn(Optional.of(qn));
    }

    @Test
    void servesHelpTextAndExampleOfAPublishedQuestionnaire() {
        when(questions.findById("q1")).thenReturn(Optional.of(question("Say it plainly.", "{\"example\":\"We started because...\"}")));
        questionnaire(Questionnaire.Status.PUBLISHED);

        QuestionHelp help = controller.help("q1");

        assertThat(help.explanation()).isEqualTo("Say it plainly.");
        assertThat(help.example()).isEqualTo("We started because...");
    }

    @Test
    void anArchivedQuestionnaireStillServesHelpBecauseItsFlowMayStillRunIt() {
        when(questions.findById("q1")).thenReturn(Optional.of(question("Hint", null)));
        questionnaire(Questionnaire.Status.ARCHIVED);

        assertThat(controller.help("q1").explanation()).isEqualTo("Hint");
    }

    @Test
    void configWithoutAnExampleOrNotJsonHasNoExample() {
        when(questions.findById("q1")).thenReturn(Optional.of(question("Hint", "not json")));
        questionnaire(Questionnaire.Status.PUBLISHED);

        assertThat(controller.help("q1").example()).isNull();
    }

    @Test
    void aDraftQuestionnaireIsNotServed() {
        when(questions.findById("q1")).thenReturn(Optional.of(question("Hint", null)));
        questionnaire(Questionnaire.Status.DRAFT);

        assertThatThrownBy(() -> controller.help("q1")).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void anUnknownQuestionIs404() {
        when(questions.findById("nope")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> controller.help("nope")).isInstanceOf(ResponseStatusException.class);
    }
}
