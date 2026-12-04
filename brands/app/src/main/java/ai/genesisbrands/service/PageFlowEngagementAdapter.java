package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.QuestionnaireAnswer;
import ai.genesisbrands.model.QuestionnaireQuestion;
import ai.genesisbrands.platform.FlowEngagementTrigger;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Fills the brain-engine-core FlowEngagementTrigger extension point: a PageFlow ending
 * in CREATE_ENGAGEMENT lands here with the visitor's captured Q&A, and this creates a
 * client-sourced Engagement (no questionnaireResponseId — payment is wired separately,
 * not by this trigger). clientUserId, when the originating FlowSession was linked to an
 * authenticated ClientUser, is stamped in at creation.
 */
@Component
@RequiredArgsConstructor
public class PageFlowEngagementAdapter implements FlowEngagementTrigger {

    private final EngagementRepository engagementRepo;
    private final EngagementOrchestratorService orchestrator;
    private final ClientUserRepository clientUserRepo;
    private final EngagementEmailService emailService;
    private final FreeRunGuard freeRunGuard;
    private final EngagementReadBack readBack;

    @Override
    public String createAndRun(List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers, String clientUserId) {
        // One free run per account and a daily cap per network address; refuses with a customer message.
        freeRunGuard.checkAndRecord(clientUserId);
        Engagement e = new Engagement();
        e.setId(UUID.randomUUID().toString());
        e.setSource(Engagement.Source.CLIENT);
        // Stamped in the same initial save, not as a follow-up update — the @Async
        // orchestrator below does its own find-by-id/save on a separate thread right
        // after commit, so setting this after creation would race it.
        e.setClientUserId(clientUserId);
        // Read-back lines resolved now from the client's own answers, and the ids needed to resume later.
        e.setReadBackJson(readBack.resolveJson(questions, answers));
        e.setLegalName(legalName(questions, answers));
        if (!answers.isEmpty() && !questions.isEmpty()) {
            e.setResumeResponseId(answers.get(0).getResponseId());
            e.setResumeQuestionnaireId(questions.get(0).getQuestionnaireId());
        }
        engagementRepo.save(e);
        String engagementId = e.getId();

        // The caller (FlowSessionService.advance()) is @Transactional, so this save isn't
        // visible to other connections yet. runEngagementWithAnswers is @Async — it runs on
        // a separate thread/transaction and would fail to find the row if fired now. Defer
        // to after the enclosing transaction commits; run immediately if there isn't one.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sendJourneyStartedEmail(clientUserId, engagementId);
                    orchestrator.runEngagementWithAnswers(engagementId, questions, answers);
                }
            });
        } else {
            sendJourneyStartedEmail(clientUserId, engagementId);
            orchestrator.runEngagementWithAnswers(engagementId, questions, answers);
        }
        return engagementId;
    }

    /** The client's registered name from setup.legalName, trimmed; null when not answered. */
    static String legalName(List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers) {
        try {
            Object v = QuestionnaireSignals.collect(questions, answers).get("setup.legalName");
            if (v == null) return null;
            String s = v.toString().strip();
            return s.isEmpty() ? null : s.length() > 200 ? s.substring(0, 200) : s;
        } catch (Exception ex) {
            return null; // a courtesy field; never stops an engagement being created
        }
    }

    private void sendJourneyStartedEmail(String clientUserId, String engagementId) {
        if (clientUserId == null) return;
        clientUserRepo.findById(clientUserId).ifPresent(u ->
            emailService.sendJourneyStarted(u.getEmail(), u.getName(), engagementId));
    }

    /** The results page; an anonymous visitor signs up first through the /register flow, and
     *  the results page claims the engagement for the new account when it opens. */
    @Override
    public String nextUrl(String engagementId, String clientUserId) {
        String results = "/your-brand/" + engagementId;
        return clientUserId != null ? results : "/register?next=" + URLEncoder.encode(results, StandardCharsets.UTF_8);
    }
}
