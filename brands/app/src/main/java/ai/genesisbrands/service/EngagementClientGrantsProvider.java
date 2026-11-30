package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Set;
import java.util.stream.Collectors;

/** Genesis Brands' answer to {@link ClientGrantsProvider}: the keys in the client's grant ledger
 *  that have not expired. */
@Component
@RequiredArgsConstructor
public class EngagementClientGrantsProvider implements ClientGrantsProvider {

    private final ClientGrantService grants;

    @Override
    public Set<String> ownedKeys(String clientUserId) {
        Instant now = Instant.now();
        return grants.forClient(clientUserId).stream()
            .filter(g -> g.getExpiresAt() == null || g.getExpiresAt().isAfter(now))
            .map(ClientGrant::getGrantKey)
            .collect(Collectors.toSet());
    }
}
