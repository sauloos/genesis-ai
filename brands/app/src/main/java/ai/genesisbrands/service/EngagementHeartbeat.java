package ai.genesisbrands.service;

import ai.genesisbrands.repository.EngagementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The sign of life for runs in this process. Every run registers its engagement id; one scheduled
 * beat stamps them all, so a model call that takes minutes still shows a fresh heartbeat, and a
 * process killed by a deploy simply stops beating. {@link EngagementDeadRunSweeper} reads the gap.
 */
@Component
public class EngagementHeartbeat {

    private static final Logger log = LoggerFactory.getLogger(EngagementHeartbeat.class);

    private final EngagementRepository repo;
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    public EngagementHeartbeat(EngagementRepository repo) {
        this.repo = repo;
    }

    public void register(String engagementId) { running.add(engagementId); }

    public void unregister(String engagementId) { running.remove(engagementId); }

    @Scheduled(fixedDelayString = "${genesis.engagements.heartbeat-ms:30000}")
    public void beat() {
        if (running.isEmpty()) return;
        try {
            repo.beat(Set.copyOf(running), Instant.now());
        } catch (RuntimeException e) {
            log.warn("Could not write the engagement heartbeat: {}", e.getMessage());
        }
    }
}
