package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EngagementClientGrantsProviderTest {

    private static ClientGrant grant(String key, Instant expires) {
        ClientGrant g = new ClientGrant();
        g.setGrantKey(key);
        g.setExpiresAt(expires);
        return g;
    }

    @Test
    void expiredGrantsAreLeftOut() {
        ClientGrantService svc = mock(ClientGrantService.class);
        when(svc.forClient("c1")).thenReturn(List.of(
            grant("package.basic", null),
            grant("plan.pro", Instant.now().plus(5, ChronoUnit.DAYS)),
            grant("plan.old", Instant.now().minus(1, ChronoUnit.DAYS))));
        assertThat(new EngagementClientGrantsProvider(svc).ownedKeys("c1"))
            .containsExactlyInAnyOrder("package.basic", "plan.pro");
    }
}
