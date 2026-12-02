package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Finds runs whose heartbeat stopped (a deploy or crash killed the process) within minutes, instead
 * of waiting for {@link EngagementStaleRunSweeper}'s 90. A dead run is treated as a failure: the
 * first is resumed from its saved work, a second goes to a person. Runs that never beat (started
 * before heartbeats existed) are left to the slow sweeper.
 */
@Component
public class EngagementDeadRunSweeper {

    private static final Logger log = LoggerFactory.getLogger(EngagementDeadRunSweeper.class);
    static final String MESSAGE = "The run stopped (the service restarted) before it finished.";

    private final EngagementRepository repo;
    private final EngagementFailureHandler failures;
    private final EngagementOrchestratorService orchestrator;
    private final Duration stale;

    public EngagementDeadRunSweeper(EngagementRepository repo, EngagementFailureHandler failures,
                                    EngagementOrchestratorService orchestrator,
                                    @Value("${genesis.engagements.heartbeat-stale-seconds:240}") long seconds) {
        this.repo = repo;
        this.failures = failures;
        this.orchestrator = orchestrator;
        this.stale = Duration.ofSeconds(Math.max(seconds, 30));
    }

    @Scheduled(fixedDelayString = "${genesis.engagements.dead-sweep-ms:60000}",
        initialDelayString = "${genesis.engagements.dead-sweep-ms:60000}")
    public void sweep() {
        sweep(Instant.now());
    }

    int sweep(Instant now) {
        Instant cutoff = now.minus(stale);
        int handled = 0;
        for (String id : repo.findDeadRunIds(EngagementStaleRunSweeper.ACTIVE, cutoff)) {
            try {
                // Only one replica wins the claim.
                if (repo.claimDeadRun(id, EngagementStaleRunSweeper.ACTIVE, cutoff, now) == 0) continue;
                handled++;
                log.warn("Engagement {} stopped beating before {}; treating the run as failed", id, cutoff);
                if (failures.onFailure(id, MESSAGE) == EngagementFailureHandler.Decision.RETRY) {
                    orchestrator.resume(id);
                }
            } catch (Exception e) {
                log.warn("Could not recover dead run {}: {}", id, e.getMessage());
            }
        }
        return handled;
    }
}
