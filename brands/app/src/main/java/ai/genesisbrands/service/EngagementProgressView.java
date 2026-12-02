package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Turns an engagement's stored progress record into the generic {@link ClientWorkItem.Progress} the
 * client widgets read, plus the customer-safe failure wording. Pure: no repository, no clock.
 */
final class EngagementProgressView {

    static final String FAILURE_MESSAGE =
        "We hit a problem finishing your brand. We've been told and are looking into it.";
    static final String HAND_FINISH_MESSAGE =
        "A person on our team will finish your brand by hand and email you when all three directions are ready.";

    private EngagementProgressView() {}

    static String failureMessage(Engagement e) {
        return e.getHandFinishAt() != null ? HAND_FINISH_MESSAGE : FAILURE_MESSAGE;
    }

    /** The label of the step a run is on, or null when there is no record yet. */
    static String activeLabel(Engagement e, ObjectMapper mapper) {
        EngagementProgress p = EngagementProgress.parse(e.getProgressJson(), mapper);
        if (p == null) return null;
        EngagementProgress.Step a = p.active();
        return a == null ? null : a.label();
    }

    /** Null when the engagement has no progress record (older runs). */
    static ClientWorkItem.Progress of(Engagement e, ObjectMapper mapper, ClientWorkItem.Estimate estimate) {
        EngagementProgress p = EngagementProgress.parse(e.getProgressJson(), mapper);
        if (p == null) return null;
        List<ClientWorkItem.Step> shared = new ArrayList<>();
        Map<String, List<ClientWorkItem.Step>> groups = new LinkedHashMap<>();
        for (EngagementProgress.Step s : p.steps()) {
            ClientWorkItem.Step out = new ClientWorkItem.Step(s.key(), s.label(), s.state(), s.detail(),
                instant(s.startedAt()), instant(s.finishedAt()));
            if (s.group() == null) shared.add(out);
            else groups.computeIfAbsent(s.group(), k -> new ArrayList<>()).add(out);
        }
        List<ClientWorkItem.Group> grouped = new ArrayList<>();
        groups.forEach((k, v) -> grouped.add(new ClientWorkItem.Group(k, titleCase(k), v)));
        return new ClientWorkItem.Progress(shared, grouped, instant(p.startedAt()), e.getHeartbeatAt(),
            estimate, readBack(e, mapper));
    }

    static List<String> readBack(Engagement e, ObjectMapper mapper) {
        if (e.getReadBackJson() == null) return List.of();
        try {
            return mapper.readValue(e.getReadBackJson(), new TypeReference<List<String>>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private static Instant instant(long millis) {
        return millis <= 0 ? null : Instant.ofEpochMilli(millis);
    }

    private static String titleCase(String s) {
        return s.isEmpty() ? s : s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
    }
}
