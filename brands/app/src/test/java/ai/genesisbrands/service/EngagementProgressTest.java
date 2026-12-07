package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.EvaluationResult;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class EngagementProgressTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Instant t0 = Instant.parse("2026-12-01T10:00:00Z");

    // ---- recording ----

    @Test
    void recordsStepBoundariesAndSurvivesAJsonRoundTrip() {
        EngagementProgress p = new EngagementProgress(1000);
        p.begin("words", "ANCHORED", "Words", null, 2000);
        p.done("words", "ANCHORED", null, 5000);
        p.begin("logo", "ANCHORED", "Logo", "Attempt 1", 5000);
        EngagementProgress back = EngagementProgress.parse(p.toJson(mapper), mapper);
        assertThat(back.isDone("words", "ANCHORED")).isTrue();
        assertThat(back.isDone("logo", "ANCHORED")).isFalse();
        assertThat(back.active().key()).isEqualTo("logo");
        assertThat(back.steps().get(0).durationMillis()).isEqualTo(3000);
    }

    @Test
    void failActiveMarksTheStepTheRunDiedOn() {
        EngagementProgress p = new EngagementProgress(0);
        p.begin("logo", "EVOLVED", "Logo", null, 10);
        p.failActive(20);
        assertThat(p.steps().get(0).state()).isEqualTo(EngagementProgress.FAILED);
        assertThat(p.active()).isNull();
    }

    @Test
    void trackerWritesTheRecordAndAHeartbeatAtEachBoundary() {
        EngagementRepository repo = mock(EngagementRepository.class);
        Engagement e = new Engagement();
        e.setId("e1");
        EngagementProgressTracker t = new EngagementProgressTracker(e, repo, mapper, Clock.fixed(t0, ZoneOffset.UTC));
        t.begin("words", "ANCHORED", "Words", null);
        t.done("words", "ANCHORED", null);
        assertThat(e.getHeartbeatAt()).isEqualTo(t0);
        assertThat(EngagementProgress.parse(e.getProgressJson(), mapper).isDone("words", "ANCHORED")).isTrue();
        verify(repo, atLeast(2)).updateProgress(eq("e1"), anyString(), eq(t0));
    }

    @Test
    void aFailedProgressWriteNeverFailsTheRun() {
        EngagementRepository repo = mock(EngagementRepository.class);
        when(repo.updateProgress(any(), any(), any())).thenThrow(new RuntimeException("db down"));
        Engagement e = new Engagement();
        e.setId("e1");
        EngagementProgressTracker t = new EngagementProgressTracker(e, repo, mapper, Clock.fixed(t0, ZoneOffset.UTC));
        t.begin("words", null, "Words", null);   // does not throw
        assertThat(t.record().active().key()).isEqualTo("words");
    }

    @Test
    void aResumedTrackerKeepsDoneStepsAndReopensTheRest() {
        EngagementRepository repo = mock(EngagementRepository.class);
        Engagement e = new Engagement();
        e.setId("e1");
        EngagementProgressTracker first = new EngagementProgressTracker(e, repo, mapper, Clock.fixed(t0, ZoneOffset.UTC));
        first.begin("words", "ANCHORED", "Words", null);
        first.done("words", "ANCHORED", null);
        first.begin("logo", "ANCHORED", "Logo", null);
        first.failActive();
        EngagementProgressTracker second = new EngagementProgressTracker(e, repo, mapper, Clock.fixed(t0, ZoneOffset.UTC));
        assertThat(second.isDone("words", "ANCHORED")).isTrue();
        assertThat(second.isDone("logo", "ANCHORED")).isFalse();
        assertThat(second.record().steps().stream().noneMatch(s -> EngagementProgress.FAILED.equals(s.state()))).isTrue();
    }

    @Test
    void evaluatorRoundsBecomeStepDetail() {
        EngagementRepository repo = mock(EngagementRepository.class);
        Engagement e = new Engagement();
        e.setId("e1");
        EngagementProgressTracker t = new EngagementProgressTracker(e, repo, mapper, Clock.fixed(t0, ZoneOffset.UTC));
        t.begin("understand", null, "Understanding", null);
        t.onRound("purpose-playbook", "e1", 1, 3, EvaluationResult.Verdict.REVISE);
        assertThat(t.record().active().detail()).isEqualTo("Draft 1 sent back, writing draft 2");
        t.done("understand", null, null);
        t.begin("logo", "ANCHORED", "Logo", null);
        t.onRound("logo", "e1", 2, 3, EvaluationResult.Verdict.REVISE);
        assertThat(t.record().active().detail()).isEqualTo("Attempt 3 of 3");
    }

    // ---- estimates ----

    private EngagementProgress completeRun(double minutesPerStep) {
        EngagementProgress p = new EngagementProgress(0);
        long ms = (long) (minutesPerStep * 60000);
        for (String g : List.of("ANCHORED", "EVOLVED", "DISRUPTIVE")) {
            for (String k : List.of("words", "visual", "logo", "playbook", "book")) {
                p.begin(k, g, k, null, 1);
                p.done(k, g, null, 1 + ms);
            }
        }
        return p;
    }

    @Test
    void medianHandlesOddAndEvenCounts() {
        assertThat(ProgressEstimator.median(List.of(3.0, 1.0, 2.0))).isEqualTo(2.0);
        assertThat(ProgressEstimator.median(List.of(1.0, 2.0, 3.0, 10.0))).isEqualTo(2.5);
    }

    @Test
    void historyNeedsThreeCompleteRunsElseFallsBackToTheFixedTable() {
        assertThat(ProgressEstimator.fromHistory(List.of(completeRun(1), completeRun(1)))).isEmpty();
        assertThat(ProgressEstimator.fromHistory(List.of(new EngagementProgress(0), completeRun(1), completeRun(1), completeRun(1))))
            .isPresent();
    }

    @Test
    void historyOverridesTheTableForStepsItHasSeen() {
        Map<String, Double> m = ProgressEstimator.fromHistory(List.of(completeRun(4), completeRun(4), completeRun(4))).orElseThrow();
        assertThat(m.get("logo")).isEqualTo(4.0);
        assertThat(m.get("understand")).isEqualTo(ProgressEstimator.FIXED_MINUTES.get("understand"));
    }

    @Test
    void rangeWidensTheTotalAndGrowsWithDirectionsBuiltOneAfterAnother() {
        ClientWorkItem.Estimate three = ProgressEstimator.rangeOf(ProgressEstimator.FIXED_MINUTES, 3, 1);
        ClientWorkItem.Estimate one = ProgressEstimator.rangeOf(ProgressEstimator.FIXED_MINUTES, 1, 1);
        assertThat(three.minMinutes()).isPositive().isLessThan(three.maxMinutes());
        assertThat(three.maxMinutes()).isGreaterThan(one.maxMinutes());
    }

    @Test
    void directionsBuiltSideBySideTakeAsLongAsOne_alongTheirLongestPath() {
        // shared 7+2+0.5+1.5 = 11; one direction max(words 1, visual 1 + logo 2) + 1.5 + 1.5 = 6 → 17
        ClientWorkItem.Estimate parallel = ProgressEstimator.rangeOf(ProgressEstimator.FIXED_MINUTES, 3, 3);
        assertThat(parallel).isEqualTo(ProgressEstimator.rangeOf(ProgressEstimator.FIXED_MINUTES, 1, 1));
        assertThat(parallel).isEqualTo(new ClientWorkItem.Estimate(13, 24));
    }

    @Test
    void parallelStepsEachKeepTheirOwnReviewRounds() throws Exception {
        EngagementRepository repo = mock(EngagementRepository.class);
        Engagement e = new Engagement();
        e.setId("e1");
        EngagementProgressTracker t = new EngagementProgressTracker(e, repo, mapper, Clock.fixed(t0, ZoneOffset.UTC));
        List<String> groups = List.of("ANCHORED", "EVOLVED", "DISRUPTIVE");
        List<Thread> threads = new ArrayList<>();
        for (String g : groups) {
            threads.add(new Thread(() -> {
                t.begin("words", g, "Words", null);
                t.begin("logo", g, "Logo", null);
                for (int i = 0; i < 50; i++) {
                    t.forStep("logo", g).onRound("logo", "e1", 1, 3, EvaluationResult.Verdict.REVISE);
                    t.forStep("words", g).onRound("copy", "e1", 2, 3, EvaluationResult.Verdict.ACCEPT);
                }
                t.done("words", g, null);
            }));
        }
        for (Thread th : threads) th.start();
        for (Thread th : threads) th.join();
        EngagementProgress p = EngagementProgress.parse(e.getProgressJson(), mapper);
        for (String g : groups) {
            assertThat(p.isDone("words", g)).isTrue();
            assertThat(p.steps()).filteredOn(s -> s.key().equals("logo") && g.equals(s.group()))
                .singleElement().satisfies(s -> assertThat(s.detail()).isEqualTo("Attempt 2 of 3"));
        }
        assertThat(p.steps()).hasSize(6);
    }

    @Test
    void estimatorUsesTheFixedTableWhenThereIsNoHistoryOrTheLookupFails() {
        EngagementRepository repo = mock(EngagementRepository.class);
        when(repo.findTop20ByStatusAndSourceOrderByUpdatedAtDesc(any(), any())).thenThrow(new RuntimeException("x"));
        ClientWorkItem.Estimate est = new ProgressEstimator(repo, mapper).estimate(3);
        assertThat(est).isEqualTo(ProgressEstimator.rangeOf(ProgressEstimator.FIXED_MINUTES, 3, 3));
    }

    // ---- retry once, then hand-finish ----

    private Engagement stored(Integer failures) {
        Engagement e = new Engagement();
        e.setId("e1");
        e.setClientUserId("u1");
        e.setStatus(Engagement.Status.RUNNING);
        e.setRunFailures(failures);
        return e;
    }

    @Test
    void policyRetriesOnceThenHandsToAPerson() {
        assertThat(EngagementFailureHandler.decide(0)).isEqualTo(EngagementFailureHandler.Decision.RETRY);
        assertThat(EngagementFailureHandler.decide(1)).isEqualTo(EngagementFailureHandler.Decision.HAND_FINISH);
        assertThat(EngagementFailureHandler.decide(5)).isEqualTo(EngagementFailureHandler.Decision.HAND_FINISH);
    }

    @Test
    void firstFailureResumesSilentlyAndAlertsNobody() {
        EngagementRepository repo = mock(EngagementRepository.class);
        EngagementEmailService mail = mock(EngagementEmailService.class);
        Engagement e = stored(null);
        when(repo.findById("e1")).thenReturn(Optional.of(e));
        var d = new EngagementFailureHandler(repo, mail, contacts("team@x.test")).onFailure("e1", "boom");
        assertThat(d).isEqualTo(EngagementFailureHandler.Decision.RETRY);
        assertThat(e.getStatus()).isEqualTo(Engagement.Status.RUNNING);
        assertThat(e.getRunFailures()).isEqualTo(1);
        assertThat(e.getHandFinishAt()).isNull();
        verifyNoInteractions(mail);
    }

    @Test
    void secondFailureMarksForHandFinishAndAlertsTheTeam() {
        EngagementRepository repo = mock(EngagementRepository.class);
        EngagementEmailService mail = mock(EngagementEmailService.class);
        Engagement e = stored(1);
        when(repo.findById("e1")).thenReturn(Optional.of(e));
        var d = new EngagementFailureHandler(repo, mail, contacts("team@x.test")).onFailure("e1", "boom");
        assertThat(d).isEqualTo(EngagementFailureHandler.Decision.HAND_FINISH);
        assertThat(e.getStatus()).isEqualTo(Engagement.Status.FAILED);
        assertThat(e.getHandFinishAt()).isNotNull();
        verify(mail).sendTeamAlert(eq("team@x.test"), anyString(), anyString());
    }

    @Test
    void deadRunSweeperHandlesOnlyRunsItWinsAndResumesOnRetry() {
        EngagementRepository repo = mock(EngagementRepository.class);
        EngagementFailureHandler failures = mock(EngagementFailureHandler.class);
        EngagementOrchestratorService orch = mock(EngagementOrchestratorService.class);
        Instant now = Instant.parse("2026-12-01T12:00:00Z");
        Instant cutoff = now.minus(Duration.ofSeconds(240));
        when(repo.findDeadRunIds(EngagementStaleRunSweeper.ACTIVE, cutoff)).thenReturn(List.of("a", "b", "c"));
        when(repo.claimDeadRun("a", EngagementStaleRunSweeper.ACTIVE, cutoff, now)).thenReturn(1);
        when(repo.claimDeadRun("b", EngagementStaleRunSweeper.ACTIVE, cutoff, now)).thenReturn(0); // another replica won
        when(repo.claimDeadRun("c", EngagementStaleRunSweeper.ACTIVE, cutoff, now)).thenReturn(1);
        when(failures.onFailure(eq("a"), anyString())).thenReturn(EngagementFailureHandler.Decision.RETRY);
        when(failures.onFailure(eq("c"), anyString())).thenReturn(EngagementFailureHandler.Decision.HAND_FINISH);
        int n = new EngagementDeadRunSweeper(repo, failures, orch, 240).sweep(now);
        assertThat(n).isEqualTo(2);
        verify(orch).resume("a");
        verify(orch, never()).resume("b");
        verify(orch, never()).resume("c");
    }

    // ---- read-back ----

    @Test
    void readBackFillsOnlyWhenEverySlotIsAnswered() {
        Map<String, Object> signals = Map.of("business.name", "Rosa's Bakery", "feel", List.of("warm", "honest", "local"));
        assertThat(EngagementReadBack.fill("You are {business.name}.", signals)).isEqualTo("You are Rosa's Bakery.");
        assertThat(EngagementReadBack.fill("You want to feel {feel}.", signals)).isEqualTo("You want to feel warm, honest and local.");
        assertThat(EngagementReadBack.fill("You sell {product}.", signals)).isNull();
    }

    @Test
    void readBackResolvesSectionTemplatesFromTheClientsOwnSignalsOnly() {
        String sections = "[{\"reflect\":\"You are {business.name}.\"},{\"reflect\":\"You serve {audience}.\"},{\"title\":\"no reflect\"}]";
        List<String> lines = EngagementReadBack.resolve(sections, Map.of("business.name", "Rosa's"), mapper);
        assertThat(lines).containsExactly("You are Rosa's.");
        assertThat(EngagementReadBack.resolve(null, Map.of(), mapper)).isEmpty();
        assertThat(EngagementReadBack.resolve("not json", Map.of(), mapper)).isEmpty();
    }

    @Test
    void readBackCapsLineCountAndLength() {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < 20; i++) parts.add("{\"reflect\":\"Line " + i + " " + "x".repeat(500) + "\"}");
        List<String> lines = EngagementReadBack.resolve("[" + String.join(",", parts) + "]", Map.of(), mapper);
        assertThat(lines).hasSize(EngagementReadBack.MAX_LINES);
        assertThat(lines.get(0).length()).isLessThanOrEqualTo(EngagementReadBack.MAX_LENGTH);
    }

    private static ai.genesisbrands.contacts.TeamContacts contacts(String email) {
        var c = mock(ai.genesisbrands.contacts.TeamContacts.class);
        when(c.email(anyString())).thenReturn(email);
        return c;
    }
}
