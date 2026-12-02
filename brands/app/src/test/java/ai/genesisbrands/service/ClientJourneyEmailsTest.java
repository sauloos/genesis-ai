package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.mail.EmailLayout.Rendered;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ClientJourneyEmailsTest {

    private static List<Rendered> all() {
        return List.of(
            ClientJourneyEmails.journeyStarted("Maya", "https://x.test/live/home"),
            ClientJourneyEmails.directionsReady("Maya", "Cooked by a nurse.", "EVOLVED", "https://x.test/live/home?choose=1"),
            ClientJourneyEmails.takingLonger("Maya", "https://x.test/live/home"),
            ClientJourneyEmails.problem("Maya", "mailto:support@x.test"));
    }

    @Test
    void noTemplateMentionsThePlaybook() {
        for (Rendered r : all()) {
            assertThat((r.subject() + r.html() + r.text()).toLowerCase()).doesNotContain("playbook");
        }
    }

    @Test
    void everyTemplateHasHtmlAndTextAndTheButtonLink() {
        for (Rendered r : all()) {
            assertThat(r.html()).startsWith("<!doctype html>").contains("Genesis Brands", "<table", "href=\"");
            assertThat(r.text()).startsWith("Hello Maya,").containsAnyOf("http", "mailto:").doesNotContain("<table");
        }
    }

    @Test
    void journeyStartedAlwaysSaysThreeDirectionsAndLinksToProgress() {
        Rendered r = ClientJourneyEmails.journeyStarted(null, "https://x.test/live/home");
        assertThat(r.text()).startsWith("Hello,").contains("three directions", "https://x.test/live/home");
        assertThat(r.html()).doesNotContain("/your-brand/");
    }

    @Test
    void directionsReadySaysPreviewsAndQuotesTheTagline() {
        Rendered r = ClientJourneyEmails.directionsReady("Maya", "Cooked <by> a nurse.", "EVOLVED", "https://x.test/live/home?choose=1");
        assertThat(r.text()).contains("previews", "choose one and a package to keep it",
            "\"Cooked <by> a nurse.\" (Evolved)", "https://x.test/live/home?choose=1");
        assertThat(r.html()).contains("Cooked &lt;by&gt; a nurse.").doesNotContain("<by>");
        assertThat(ClientJourneyEmails.directionsReady("Maya", null, null, "u").html()).doesNotContain("<blockquote");
    }

    @Test
    void problemHasNoTryAgainAndPointsToReply() {
        Rendered r = ClientJourneyEmails.problem("Maya", "mailto:support@x.test");
        assertThat(r.text().toLowerCase()).doesNotContain("try again").contains("reply to this email", "by hand");
        assertThat(r.html()).contains("mailto:support@x.test", "Contact us");
    }

    @Test
    void taglineIsEvolvedElseFirstNonBlank() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("ANCHORED", "A");
        m.put("EVOLVED", "E");
        assertThat(ClientJourneyEmails.pickTagline(m).getValue()).isEqualTo("E");
        m.put("EVOLVED", " ");
        assertThat(ClientJourneyEmails.pickTagline(m).getValue()).isEqualTo("A");
        assertThat(ClientJourneyEmails.pickTagline(Map.of())).isNull();
    }

    @Test
    void slowRuleIsTwiceTheEstimateMax() {
        Instant start = Instant.parse("2026-12-01T10:00:00Z");
        assertThat(EngagementSlowRunNotifier.isSlow(start, 40, start.plus(Duration.ofMinutes(79)))).isFalse();
        assertThat(EngagementSlowRunNotifier.isSlow(start, 40, start.plus(Duration.ofMinutes(81)))).isTrue();
        assertThat(EngagementSlowRunNotifier.isSlow(null, 40, start)).isFalse();
    }

    private static Engagement run(String id, Instant created) {
        Engagement e = new Engagement();
        e.setId(id);
        e.setCreatedAt(created);
        e.setClientEmail("maya@example.com");
        return e;
    }

    @Test
    void slowEmailGoesOutOnceAndOnlyForSlowRuns() {
        EngagementRepository repo = mock(EngagementRepository.class);
        ProgressEstimator est = mock(ProgressEstimator.class);
        EngagementEmailService mail = mock(EngagementEmailService.class);
        when(est.estimate(3)).thenReturn(new ClientWorkItem.Estimate(20, 40));
        Instant now = Instant.parse("2026-12-01T12:00:00Z");
        Engagement slow = run("slow", now.minus(Duration.ofMinutes(90)));
        Engagement fresh = run("fresh", now.minus(Duration.ofMinutes(10)));
        when(repo.findRunsWithoutSlowNotice(any(), any())).thenReturn(List.of(slow, fresh));
        when(repo.claimSlowNotice(eq("slow"), any())).thenReturn(1, 0);   // the second sweep loses the claim
        var notifier = new EngagementSlowRunNotifier(repo, est, mail, new ObjectMapper(), 3);

        assertThat(notifier.sweep(now)).isEqualTo(1);
        assertThat(notifier.sweep(now.plusSeconds(120))).isEqualTo(0);
        verify(mail, times(1)).sendTakingLonger(slow);
        verify(mail, never()).sendTakingLonger(fresh);
        verify(repo, never()).claimSlowNotice(eq("fresh"), any());
    }

    @Test
    void handFinishTellsTheClientOnce() {
        EngagementRepository repo = mock(EngagementRepository.class);
        EngagementEmailService mail = mock(EngagementEmailService.class);
        Engagement e = run("e1", Instant.now());
        e.setRunFailures(1);
        when(repo.findById("e1")).thenReturn(Optional.of(e));
        when(repo.claimProblemNotice(eq("e1"), any())).thenReturn(1);
        new EngagementFailureHandler(repo, mail, contacts("team@x.test")).onFailure("e1", "boom");
        verify(mail).sendRunProblem(e);

        when(repo.claimProblemNotice(eq("e1"), any())).thenReturn(0);
        new EngagementFailureHandler(repo, mail, contacts("team@x.test")).onFailure("e1", "boom again");
        verify(mail, times(1)).sendRunProblem(e);
    }

    @Test
    void problemAndSlowResolveTheClientAddressFromTheAccountWhenMissing() {
        ClientUserRepository users = mock(ClientUserRepository.class);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<org.springframework.mail.javamail.JavaMailSender> none =
            mock(org.springframework.beans.factory.ObjectProvider.class);
        EngagementEmailService svc = new EngagementEmailService(none, users, "a@b.test", "https://x.test", "/live/home", contacts("s@x.test"));
        Engagement e = new Engagement();
        e.setId("e9");
        e.setClientUserId("u1");
        svc.sendTakingLonger(e);
        svc.sendRunProblem(e);
        verify(users, times(2)).findById("u1");   // mail unavailable: inert, no throw
        verify(none, never()).getIfAvailable();   // nothing to send to without an address
    }

    private static ai.genesisbrands.contacts.TeamContacts contacts(String email) {
        var c = mock(ai.genesisbrands.contacts.TeamContacts.class);
        when(c.email(anyString())).thenReturn(email);
        return c;
    }
}
