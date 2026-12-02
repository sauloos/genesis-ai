package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClientEmailBackfillTest {

    private final ClientUserRepository users = mock(ClientUserRepository.class);
    private final AdminAuthHelper auth = mock(AdminAuthHelper.class);
    private final ClientManagementController controller = new ClientManagementController(
        users, mock(EngagementRepository.class), mock(ClientGrantRepository.class), auth, mock(AdminSessionService.class));
    private final MockHttpServletRequest req = new MockHttpServletRequest();

    private ClientUser user(Instant confirmed) {
        ClientUser u = new ClientUser();
        u.setEmailConfirmedAt(confirmed);
        return u;
    }

    @Test
    void dryRunCountsWithoutWriting() {
        when(auth.isAdminRequest(any())).thenReturn(true);
        when(users.findAll()).thenReturn(List.of(user(null), user(null), user(Instant.now())));
        var body = controller.backfillEmailConfirmed(true, req).getBody();
        assertThat(body).containsEntry("count", 2).containsEntry("dryRun", true);
        verify(users, never()).saveAll(any());
    }

    @Test
    void realRunStampsOnlyUnconfirmedAccounts() {
        when(auth.isAdminRequest(any())).thenReturn(true);
        ClientUser a = user(null);
        Instant earlier = Instant.parse("2026-01-01T00:00:00Z");
        ClientUser b = user(earlier);
        when(users.findAll()).thenReturn(List.of(a, b));
        var body = controller.backfillEmailConfirmed(false, req).getBody();
        assertThat(body).containsEntry("count", 1).containsEntry("dryRun", false);
        assertThat(a.getEmailConfirmedAt()).isNotNull();
        assertThat(b.getEmailConfirmedAt()).isEqualTo(earlier);
        verify(users).saveAll(List.of(a));
    }

    @Test
    void anonymousIsRejected() {
        assertThat(controller.backfillEmailConfirmed(false, req).getStatusCode().value()).isEqualTo(401);
        verify(users, never()).saveAll(any());
    }
}
