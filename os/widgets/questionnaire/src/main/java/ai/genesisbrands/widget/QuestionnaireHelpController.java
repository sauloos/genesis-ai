package ai.genesisbrands.widget;

import ai.genesisbrands.model.Questionnaire;
import ai.genesisbrands.model.QuestionnaireQuestion;
import ai.genesisbrands.repository.QuestionnaireQuestionRepository;
import ai.genesisbrands.repository.QuestionnaireRepository;
import ai.genesisbrands.service.QuestionHelp;
import ai.genesisbrands.service.QuestionHelpProvider;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The questionnaire widget's own backend for its "Need a hand?" drawer. Read-only: it returns what
 * the {@link QuestionHelpProvider} says about one question of a released (not draft) questionnaire and never
 * touches an answer. A draft's questions are a 404. An archived questionnaire still counts: the
 * live instrument may be archived while its flow keeps serving it.
 */
@RestController
@RequestMapping("/api/public/questionnaire/questions/{questionId}")
public class QuestionnaireHelpController {

    private final QuestionnaireQuestionRepository questions;
    private final QuestionnaireRepository questionnaires;
    private final QuestionHelpProvider provider;

    public QuestionnaireHelpController(QuestionnaireQuestionRepository questions,
                                       QuestionnaireRepository questionnaires, QuestionHelpProvider provider) {
        this.questions = questions;
        this.questionnaires = questionnaires;
        this.provider = provider;
    }

    @GetMapping("/help")
    public QuestionHelp help(@PathVariable String questionId) {
        QuestionnaireQuestion question = questions.findById(questionId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such question"));
        boolean released = questionnaires.findById(question.getQuestionnaireId())
            .map(q -> q.getStatus() != Questionnaire.Status.DRAFT).orElse(false);
        if (!released) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such question");
        QuestionHelp help = provider.helpFor(question);
        return help == null ? QuestionHelp.NONE : help;
    }
}
