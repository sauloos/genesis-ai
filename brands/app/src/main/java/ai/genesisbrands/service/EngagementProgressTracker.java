package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.EvaluationResult;
import ai.genesisbrands.agent.core.RefinementLoop;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;

/**
 * Writes one run's step boundaries onto its engagement. One instance per pipeline attempt, bound
 * to the in-memory engagement the orchestrator holds, so the orchestrator's own full saves carry
 * the same record the targeted {@code updateProgress} writes (a step boundary never waits for, or
 * is overwritten by, a bigger save). Also the {@link RefinementLoop.RoundListener} that turns
 * evaluator rounds into step details ("Draft 2 sent back").
 * <p>
 * Thread-safe: a run's directions, and steps inside a direction, run side by side.
 */
public class EngagementProgressTracker implements RefinementLoop.RoundListener {

    private final Engagement engagement;
    private final EngagementRepository repo;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final EngagementProgress progress;

    public EngagementProgressTracker(Engagement engagement, EngagementRepository repo, ObjectMapper mapper, Clock clock) {
        this.engagement = engagement;
        this.repo = repo;
        this.mapper = mapper;
        this.clock = clock;
        EngagementProgress existing = EngagementProgress.parse(engagement.getProgressJson(), mapper);
        if (existing == null) {
            existing = new EngagementProgress(clock.millis());
        } else {
            existing.resetUnfinished(); // a resumed run: finished steps stay, the rest start again
        }
        this.progress = existing;
        persist();
    }

    public synchronized EngagementProgress record() { return progress; }

    public synchronized boolean isDone(String key, String group) { return progress.isDone(key, group); }

    public synchronized void begin(String key, String group, String label, String detail) {
        progress.begin(key, group, label, detail, clock.millis());
        persist();
    }

    public synchronized void expect(String key, String group, String label) {
        progress.expect(key, group, label);
    }

    public synchronized void done(String key, String group, String detail) {
        progress.done(key, group, detail, clock.millis());
        persist();
    }

    public synchronized void failActive() {
        progress.failActive(clock.millis());
        persist();
    }

    /**
     * An evaluator round finished on the step that is active now. Only right while one step runs
     * at a time; steps that run side by side each listen through {@link #forStep}.
     */
    @Override
    public synchronized void onRound(String agentName, String engagementId, int round, int max, EvaluationResult.Verdict verdict) {
        EngagementProgress.Step s = progress.active();
        if (s == null) return;
        progress.detail(s.key(), s.group(), detailFor(s.key(), round, max, verdict));
        persist();
    }

    /** A listener that writes evaluator rounds onto this one step, whatever else is running. */
    public RefinementLoop.RoundListener forStep(String key, String group) {
        return (agentName, engagementId, round, max, verdict) -> {
            synchronized (this) {
                progress.detail(key, group, detailFor(key, round, max, verdict));
                persist();
            }
        };
    }

    static String detailFor(String key, int round, int max, EvaluationResult.Verdict verdict) {
        boolean accepted = verdict == EvaluationResult.Verdict.ACCEPT;
        return switch (key) {
            case Steps.LOGO -> accepted ? "Attempt " + round + " accepted"
                : round >= max ? "Attempt " + round + " of " + max : "Attempt " + (round + 1) + " of " + max;
            case Steps.UNDERSTAND -> accepted ? "Draft " + round + " approved by our reviewer"
                : round >= max ? "Draft " + round + " reviewed" : "Draft " + round + " sent back, writing draft " + (round + 1);
            default -> accepted ? "Review round " + round + " passed" : "Review round " + round + " of " + max;
        };
    }

    /** Runs {@code work} under this tracker's lock, so it never interleaves with a progress write. */
    public synchronized void exclusively(Runnable work) {
        work.run();
    }

    private void persist() {
        String json = progress.toJson(mapper);
        Instant beat = clock.instant();
        engagement.setProgressJson(json);
        engagement.setHeartbeatAt(beat);
        try {
            repo.updateProgress(engagement.getId(), json, beat);
        } catch (RuntimeException e) {
            // Progress is for display; a failed write must never fail the run.
        }
    }

    /** Step keys a run records. */
    public static final class Steps {
        public static final String UNDERSTAND = "understand";
        public static final String BRIEFS = "briefs";
        public static final String WORDS = "words";
        public static final String VISUAL = "visual";
        public static final String LOGO = "logo";
        public static final String PLAYBOOK = "playbook";
        public static final String BOOK = "book";
        public static final String PHOTOS = "photos";
        public static final String PDFS = "pdfs";
        private Steps() {}
    }
}
