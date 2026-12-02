package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Sends the client one "taking longer than usual" email when a run passes twice the top of its
 * estimate. Idempotent: the send is claimed with a conditional update on {@code slow_notice_sent_at},
 * so a second sweep, or a second replica, never sends it again. Inert without Spring Mail.
 */
@Component
public class EngagementSlowRunNotifier {

    private static final Logger log = LoggerFactory.getLogger(EngagementSlowRunNotifier.class);

    /** The run counts as slow after this many times the estimate's upper bound. */
    static final double SLOW_FACTOR = 2.0;

    private final EngagementRepository repo;
    private final ProgressEstimator estimator;
    private final EngagementEmailService email;
    private final ObjectMapper mapper;
    private final int directions;

    public EngagementSlowRunNotifier(EngagementRepository repo, ProgressEstimator estimator,
                                     EngagementEmailService email, ObjectMapper mapper,
                                     @Value("${genesis.engagements.directions:3}") int directions) {
        this.repo = repo;
        this.estimator = estimator;
        this.email = email;
        this.mapper = mapper;
        this.directions = directions;
    }

    @Scheduled(fixedDelayString = "${genesis.engagements.slow-sweep-ms:120000}",
        initialDelayString = "${genesis.engagements.slow-sweep-ms:120000}")
    public void sweep() {
        sweep(Instant.now());
    }

    /** @return how many emails were sent in this sweep */
    int sweep(Instant now) {
        int sent = 0;
        try {
            int maxMinutes = estimator.estimate(directions).maxMinutes();
            for (Engagement e : repo.findRunsWithoutSlowNotice(EngagementStaleRunSweeper.ACTIVE, Engagement.Source.CLIENT)) {
                if (!isSlow(startOf(e), maxMinutes, now)) continue;
                if (repo.claimSlowNotice(e.getId(), now) == 0) continue;   // another sweep got it
                sent++;
                log.info("Engagement {} passed {}x its estimate; telling the client", e.getId(), SLOW_FACTOR);
                email.sendTakingLonger(e);
            }
        } catch (RuntimeException ex) {
            log.warn("Slow-run check failed: {}", ex.getMessage());
        }
        return sent;
    }

    /** When the run began: its progress record's start, else the engagement's creation. */
    private Instant startOf(Engagement e) {
        EngagementProgress p = EngagementProgress.parse(e.getProgressJson(), mapper);
        if (p != null && p.startedAt() > 0) return Instant.ofEpochMilli(p.startedAt());
        return e.getCreatedAt();
    }

    /** Pure rule: running longer than {@link #SLOW_FACTOR} times the estimate's upper bound. */
    static boolean isSlow(Instant started, int maxMinutes, Instant now) {
        if (started == null) return false;
        long limitSeconds = Math.round(maxMinutes * 60 * SLOW_FACTOR);
        return Duration.between(started, now).getSeconds() > limitSeconds;
    }
}
