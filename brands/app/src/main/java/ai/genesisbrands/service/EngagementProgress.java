package ai.genesisbrands.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * The step record of one engagement run, stored as JSON on the engagement. A pure value type:
 * it knows steps and times, never repositories. {@link EngagementProgressTracker} writes it as the
 * orchestrator crosses each step boundary; {@link EngagementWorkspaceProvider} reads it back.
 *
 * <p>Times are epoch milliseconds (0 = not yet) so the JSON round-trips without date modules.
 */
public final class EngagementProgress {

    public static final String PENDING = "pending";
    public static final String ACTIVE = "active";
    public static final String DONE = "done";
    public static final String FAILED = "failed";

    /** {@code group} is null for a shared step, or a direction name for a per-direction step. */
    public record Step(String key, String group, String label, String state, String detail,
                       long startedAt, long finishedAt) {
        Step with(String state, String detail, long startedAt, long finishedAt) {
            return new Step(key, group, label, state, detail, startedAt, finishedAt);
        }
        public long durationMillis() {
            return startedAt > 0 && finishedAt >= startedAt ? finishedAt - startedAt : 0;
        }
    }

    public record Data(long startedAt, List<Step> steps) {}

    private final long startedAt;
    private final List<Step> steps = new ArrayList<>();

    public EngagementProgress(long startedAt) {
        this.startedAt = startedAt;
    }

    public long startedAt() { return startedAt; }
    public List<Step> steps() { return List.copyOf(steps); }

    private int indexOf(String key, String group) {
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (s.key().equals(key) && java.util.Objects.equals(s.group(), group)) return i;
        }
        return -1;
    }

    public boolean isDone(String key, String group) {
        int i = indexOf(key, group);
        return i >= 0 && DONE.equals(steps.get(i).state());
    }

    /** Opens a step (or re-opens it with a fresh detail when it is already active). */
    public void begin(String key, String group, String label, String detail, long now) {
        int i = indexOf(key, group);
        if (i < 0) {
            steps.add(new Step(key, group, label, ACTIVE, detail, now, 0));
        } else {
            Step s = steps.get(i);
            long started = ACTIVE.equals(s.state()) && s.startedAt() > 0 ? s.startedAt() : now;
            steps.set(i, s.with(ACTIVE, detail, started, 0));
        }
    }

    /** Declares a step that has not started, so the client can see what is coming. */
    public void expect(String key, String group, String label) {
        if (indexOf(key, group) < 0) steps.add(new Step(key, group, label, PENDING, null, 0, 0));
    }

    public void detail(String key, String group, String detail) {
        int i = indexOf(key, group);
        if (i >= 0) {
            Step s = steps.get(i);
            steps.set(i, s.with(s.state(), detail, s.startedAt(), s.finishedAt()));
        }
    }

    public void done(String key, String group, String detail, long now) {
        int i = indexOf(key, group);
        if (i < 0) return;
        Step s = steps.get(i);
        steps.set(i, s.with(DONE, detail != null ? detail : s.detail(), s.startedAt() > 0 ? s.startedAt() : now, now));
    }

    /** The step being worked on now, or null. */
    public Step active() {
        for (Step s : steps) if (ACTIVE.equals(s.state())) return s;
        return null;
    }

    /** Marks whatever was active as failed (the run died there). */
    public void failActive(long now) {
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (ACTIVE.equals(s.state())) steps.set(i, s.with(FAILED, s.detail(), s.startedAt(), now));
        }
    }

    /** For a resumed run: failed or interrupted steps go back to pending; finished steps stay. */
    public void resetUnfinished() {
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (ACTIVE.equals(s.state()) || FAILED.equals(s.state())) steps.set(i, s.with(PENDING, null, 0, 0));
        }
    }

    public String toJson(ObjectMapper mapper) {
        try {
            return mapper.writeValueAsString(new Data(startedAt, steps));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Parses a stored record; null for blank or unreadable JSON. */
    public static EngagementProgress parse(String json, ObjectMapper mapper) {
        if (json == null || json.isBlank()) return null;
        try {
            Data d = mapper.readValue(json, new TypeReference<Data>() {});
            EngagementProgress p = new EngagementProgress(d.startedAt());
            if (d.steps() != null) p.steps.addAll(d.steps());
            return p;
        } catch (Exception e) {
            return null;
        }
    }
}
