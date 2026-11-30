package ai.genesisbrands.service;

import ai.genesisbrands.fulfilment.ClientEntitlementCodes;
import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.repository.ClientGrantRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** The codes a client holds for starter kits and print credit: their unexpired grant keys, newest first. */
@Component
public class GrantEntitlementCodes implements ClientEntitlementCodes {

    private final ClientGrantRepository grants;

    public GrantEntitlementCodes(ClientGrantRepository grants) {
        this.grants = grants;
    }

    @Override
    public List<String> activeCodes(String clientRef) {
        Instant now = Instant.now();
        return grants.findAllByClientUserIdOrderByGrantedAtDesc(clientRef).stream()
            .filter(g -> g.getExpiresAt() == null || g.getExpiresAt().isAfter(now))
            .map(ClientGrant::getGrantKey)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    }
}
