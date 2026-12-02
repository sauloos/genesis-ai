package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.FreeRunLog;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.repository.FreeRunLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FreeRunGuardTest {

    private final EngagementRepository engagements = mock(EngagementRepository.class);
    private final ClientGrantRepository grants = mock(ClientGrantRepository.class);
    private final FreeRunLogRepository log = mock(FreeRunLogRepository.class);

    private FreeRunGuard guard() { return new FreeRunGuard(engagements, grants, log, true, 1, 3); }

    private Engagement run(Engagement.Status status, Engagement.PaymentStatus pay) {
        Engagement e = new Engagement();
        e.setSource(Engagement.Source.CLIENT);
        e.setStatus(status);
        e.setPaymentStatus(pay);
        return e;
    }

    @Test
    void firstFreeRunIsAllowedAndRecorded() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1")).thenReturn(List.of());
        guard().check("c1", "1.2.3.4");
        verify(log).save(any(FreeRunLog.class));
    }

    @Test
    void secondFreeRunForTheAccountIsRefusedWithAPlainMessage() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1"))
            .thenReturn(List.of(run(Engagement.Status.DONE, Engagement.PaymentStatus.NONE)));
        assertThatThrownBy(() -> guard().check("c1", "1.2.3.4"))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode().value()).isEqualTo(429);
                assertThat(ex.getReason()).isEqualTo(FreeRunGuard.ACCOUNT_MESSAGE).doesNotContain("Exception");
            });
        verify(log, never()).save(any());
    }

    @Test
    void aFailedRunDoesNotUseUpTheFreeRun() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1"))
            .thenReturn(List.of(run(Engagement.Status.FAILED, Engagement.PaymentStatus.NONE)));
        guard().check("c1", "1.2.3.4");
        verify(log).save(any(FreeRunLog.class));
    }

    @Test
    void fourthRunFromOneAddressInADayIsRefused() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c2")).thenReturn(List.of());
        when(log.countByIpAndCreatedAtAfter(anyString(), any(Instant.class))).thenReturn(3L);
        assertThatThrownBy(() -> guard().check("c2", "9.9.9.9"))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                assertThat(ex.getStatusCode().value()).isEqualTo(429);
                assertThat(ex.getReason()).isEqualTo(FreeRunGuard.IP_MESSAGE);
            });
        verify(log, never()).save(any());
    }

    @Test
    void anonymousRunsAreLimitedByAddressOnly() {
        when(log.countByIpAndCreatedAtAfter(anyString(), any(Instant.class))).thenReturn(2L);
        guard().check(null, "9.9.9.9");
        verify(log).save(any(FreeRunLog.class));
    }

    @Test
    void aClientWithAPackageIsNotLimited() {
        ClientGrant g = new ClientGrant();
        g.setGrantKey("package.basic");
        when(grants.findAllByClientUserIdAndGrantKeyStartingWith("c3", "package.")).thenReturn(List.of(g));
        guard().check("c3", "9.9.9.9");
        verify(log, never()).save(any());
        assertThat(guard().hasPaidPackage("c3")).isTrue();
    }

    @Test
    void anExpiredGrantDoesNotCount() {
        ClientGrant g = new ClientGrant();
        g.setGrantKey("plan.growth");
        g.setExpiresAt(Instant.now().minusSeconds(60));
        when(grants.findAllByClientUserIdAndGrantKeyStartingWith("c4", "plan.")).thenReturn(List.of(g));
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c4")).thenReturn(List.of());
        assertThat(guard().hasPaidPackage("c4")).isFalse();
    }

    @Test
    void theClientAddressIsTheFirstForwardedEntryElseTheRemoteAddress() {
        HttpServletRequest req = mock(HttpServletRequest.class);
        when(req.getHeader("X-Forwarded-For")).thenReturn("5.6.7.8, 10.0.0.1");
        assertThat(FreeRunGuard.ipOf(req)).isEqualTo("5.6.7.8");
        HttpServletRequest direct = mock(HttpServletRequest.class);
        when(direct.getRemoteAddr()).thenReturn("127.0.0.1");
        assertThat(FreeRunGuard.ipOf(direct)).isEqualTo("127.0.0.1");
    }

    @Test
    void disabledMeansNoLimit() {
        new FreeRunGuard(engagements, grants, log, false, 1, 3).check("c1", "1.1.1.1");
        verify(log, never()).save(any());
    }
}
