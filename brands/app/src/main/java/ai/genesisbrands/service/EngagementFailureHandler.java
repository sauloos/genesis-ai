package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * What happens when a run fails, once. The first failure is resumed silently from the last saved
 * step (saved work is kept, the client sees nothing). The second is handed to a person: the
 * engagement is marked for hand-finishing, the team is told (log always; email when an address and
 * mail are configured), and the client sees a customer-safe message. A client can never start a retry.
 */
@Component
public class EngagementFailureHandler {

    private static final Logger log = LoggerFactory.getLogger(EngagementFailureHandler.class);

    public enum Decision { RETRY, HAND_FINISH }

    /** One automatic resume; any failure after that goes to a person. */
    static final int AUTO_RETRIES = 1;

    private final EngagementRepository repo;
    private final EngagementEmailService email;
    private final String alertEmail;

    public EngagementFailureHandler(EngagementRepository repo, EngagementEmailService email,
                                    @Value("${genesis.engagements.alert-email:}") String alertEmail) {
        this.repo = repo;
        this.email = email;
        this.alertEmail = alertEmail;
    }

    /** Pure policy: how many failures came before this one decides what happens to it. */
    static Decision decide(int failuresBefore) {
        return failuresBefore < AUTO_RETRIES ? Decision.RETRY : Decision.HAND_FINISH;
    }

    /** Records the failure on the stored engagement and says what to do next. */
    public Decision onFailure(String engagementId, String error) {
        Engagement e = repo.findById(engagementId).orElse(null);
        if (e == null) return Decision.HAND_FINISH;
        Decision decision = decide(e.failureCount());
        Instant now = Instant.now();
        e.setRunFailures(e.failureCount() + 1);
        e.setErrorMessage(error);
        e.setUpdatedAt(now);
        // Mark the step the run died on, so the record says where it stopped.
        EngagementProgress p = EngagementProgress.parse(e.getProgressJson(), new com.fasterxml.jackson.databind.ObjectMapper());
        if (p != null) {
            p.failActive(now.toEpochMilli());
            e.setProgressJson(p.toJson(new com.fasterxml.jackson.databind.ObjectMapper()));
        }
        if (decision == Decision.RETRY) {
            e.setStatus(Engagement.Status.RUNNING);
            repo.save(e);
            log.warn("Engagement {} failed ({}); resuming once from its last saved step", engagementId, error);
        } else {
            e.setStatus(Engagement.Status.FAILED);
            e.setHandFinishAt(now);
            repo.save(e);
            alert(e, error);
            // Tell the client a person is finishing it, once.
            if (repo.claimProblemNotice(e.getId(), now) > 0) email.sendRunProblem(e);
        }
        return decision;
    }

    private void alert(Engagement e, String error) {
        String line = "Engagement " + e.getId() + " failed twice and needs a person to finish it by hand. "
            + "Client user: " + e.getClientUserId() + ". Last error: " + error;
        log.error("HAND-FINISH NEEDED: {}", line);
        email.sendTeamAlert(alertEmail, "Brand needs hand-finishing: " + e.getId(),
            line + "\n\nThe queue is at /api/admin/engagements/hand-finish. Saved work is kept; "
                + "resume with POST /api/admin/engagements/" + e.getId() + "/resume once the cause is fixed.");
    }
}
