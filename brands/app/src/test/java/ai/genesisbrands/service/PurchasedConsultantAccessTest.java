package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.repository.FreeRunLogRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PurchasedConsultantAccessTest {

    private final ClientGrantRepository grants = mock(ClientGrantRepository.class);
    private final EngagementRepository engagements = mock(EngagementRepository.class);

    private PurchasedConsultantAccess access() {
        return new PurchasedConsultantAccess(new FreeRunGuard(engagements, grants, mock(FreeRunLogRepository.class), true, 1, 3));
    }

    @Test
    void noConsultantBeforeAPackageIsBought() {
        when(engagements.findAllByClientUserIdOrderByCreatedAtDesc("c1")).thenReturn(List.of());
        assertThat(access().allowed("c1")).isFalse();
        assertThatThrownBy(() -> access().requireAccess("c1"))
            .isInstanceOfSatisfying(ResponseStatusException.class, ex -> assertThat(ex.getStatusCode().value()).isEqualTo(403));
    }

    @Test
    void aPackageGrantOpensTheConsultant() {
        ClientGrant g = new ClientGrant();
        g.setGrantKey("package.medium");
        when(grants.findAllByClientUserIdAndGrantKeyStartingWith("c1", "package.")).thenReturn(List.of(g));
        assertThat(access().allowed("c1")).isTrue();
        access().requireAccess("c1");
    }

    @Test
    void noClientMeansNoAccess() {
        assertThat(access().allowed(null)).isFalse();
    }
}
