package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * How long a whole run takes, as a range of minutes, from what recent completed runs really took:
 * the median duration of each step across the last finished three-direction runs, summed over the
 * run's shape (shared steps once, per-direction steps once per direction). With too little history
 * it falls back to a fixed table. A range, never a promise.
 */
@Component
public class ProgressEstimator {

    /** Fewer completed runs than this and the history is not trusted. */
    static final int MIN_HISTORY = 3;
    static final Duration CACHE_FOR = Duration.ofMinutes(10);

    /** Fallback median minutes per step key when there is no history. */
    static final Map<String, Double> FIXED_MINUTES = Map.of(
        EngagementProgressTracker.Steps.UNDERSTAND, 7.0,
        EngagementProgressTracker.Steps.BRIEFS, 2.0,
        EngagementProgressTracker.Steps.WORDS, 1.0,
        EngagementProgressTracker.Steps.VISUAL, 1.0,
        EngagementProgressTracker.Steps.LOGO, 2.0,
        EngagementProgressTracker.Steps.PLAYBOOK, 1.5,
        EngagementProgressTracker.Steps.BOOK, 1.5,
        EngagementProgressTracker.Steps.PHOTOS, 0.5,
        EngagementProgressTracker.Steps.PDFS, 1.5);

    private static final List<String> SHARED_STEPS = List.of(
        EngagementProgressTracker.Steps.UNDERSTAND, EngagementProgressTracker.Steps.BRIEFS,
        EngagementProgressTracker.Steps.PHOTOS, EngagementProgressTracker.Steps.PDFS);

    private final EngagementRepository repo;
    private final ObjectMapper mapper;
    private final int parallelism;
    private volatile Map<String, Double> cached;
    private volatile Instant cachedAt = Instant.EPOCH;

    public ProgressEstimator(EngagementRepository repo, ObjectMapper mapper) {
        this(repo, mapper, 3);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProgressEstimator(EngagementRepository repo, ObjectMapper mapper,
                             @org.springframework.beans.factory.annotation.Value("${genesis.engagement.direction-parallelism:3}") int parallelism) {
        this.repo = repo;
        this.mapper = mapper;
        this.parallelism = Math.max(1, parallelism);
    }

    /** The whole-run range for a run with this many directions. */
    public ClientWorkItem.Estimate estimate(int directions) {
        return rangeOf(medianMinutes(), directions, parallelism);
    }

    private Map<String, Double> medianMinutes() {
        Instant now = Instant.now();
        Map<String, Double> c = cached;
        if (c != null && Duration.between(cachedAt, now).compareTo(CACHE_FOR) < 0) return c;
        Map<String, Double> fresh;
        try {
            List<EngagementProgress> history = new ArrayList<>();
            for (Engagement e : repo.findTop20ByStatusAndSourceOrderByUpdatedAtDesc(
                Engagement.Status.DONE, Engagement.Source.CLIENT)) {
                EngagementProgress p = EngagementProgress.parse(e.getProgressJson(), mapper);
                if (p != null) history.add(p);
            }
            fresh = fromHistory(history).orElse(FIXED_MINUTES);
        } catch (RuntimeException ex) {
            fresh = FIXED_MINUTES;
        }
        cached = fresh;
        cachedAt = now;
        return fresh;
    }

    /**
     * Median minutes per step key over the runs that completed all three directions; empty when
     * fewer than {@link #MIN_HISTORY} such runs exist. Steps with no history keep the fixed value.
     */
    static Optional<Map<String, Double>> fromHistory(List<EngagementProgress> runs) {
        Map<String, List<Double>> samples = new HashMap<>();
        int complete = 0;
        for (EngagementProgress p : runs) {
            long doneGroups = p.steps().stream()
                .filter(s -> s.group() != null && EngagementProgressTracker.Steps.BOOK.equals(s.key())
                    && EngagementProgress.DONE.equals(s.state())).count();
            if (doneGroups < 3) continue;
            complete++;
            for (EngagementProgress.Step s : p.steps()) {
                if (!EngagementProgress.DONE.equals(s.state()) || s.durationMillis() <= 0) continue;
                samples.computeIfAbsent(s.key(), k -> new ArrayList<>()).add(s.durationMillis() / 60000.0);
            }
        }
        if (complete < MIN_HISTORY) return Optional.empty();
        Map<String, Double> out = new HashMap<>(FIXED_MINUTES);
        samples.forEach((k, v) -> out.put(k, median(v)));
        return Optional.of(out);
    }

    static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Double::compare);
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }

    /**
     * Total minutes for the shape of the run, widened into a range (about -20% to +40%). Directions
     * run {@code parallelism} at a time, and inside one the words are written while the colours and
     * then the logo are made, so a direction takes its longest path, not the sum of its steps.
     */
    static ClientWorkItem.Estimate rangeOf(Map<String, Double> minutes, int directions, int parallelism) {
        java.util.function.ToDoubleFunction<String> m = k -> minutes.getOrDefault(k, FIXED_MINUTES.get(k));
        double total = 0;
        for (String k : SHARED_STEPS) total += m.applyAsDouble(k);
        double perDirection = Math.max(m.applyAsDouble(EngagementProgressTracker.Steps.WORDS),
                m.applyAsDouble(EngagementProgressTracker.Steps.VISUAL) + m.applyAsDouble(EngagementProgressTracker.Steps.LOGO))
            + m.applyAsDouble(EngagementProgressTracker.Steps.PLAYBOOK) + m.applyAsDouble(EngagementProgressTracker.Steps.BOOK);
        int waves = (int) Math.ceil(Math.max(1, directions) / (double) Math.max(1, parallelism));
        total += perDirection * waves;
        int min = (int) Math.max(1, Math.floor(total * 0.8));
        int max = (int) Math.max(min + 1, Math.ceil(total * 1.4));
        return new ClientWorkItem.Estimate(min, max);
    }
}
