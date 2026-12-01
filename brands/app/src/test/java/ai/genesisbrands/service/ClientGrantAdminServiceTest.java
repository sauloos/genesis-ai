package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ClientGrantAdminServiceTest {

    private final ClientGrantRepository repo = mock(ClientGrantRepository.class);
    private final ClientUserRepository users = mock(ClientUserRepository.class);
    private final ClientGrantAdminService service = new ClientGrantAdminService(repo, users);
    private final List<ClientGrant> store = new ArrayList<>();

    ClientGrantAdminServiceTest() {
        ClientUser u = new ClientUser();
        u.setId("c1");
        when(users.findByEmail("a@b.com")).thenReturn(Optional.of(u));
        when(repo.save(any())).thenAnswer(i -> { store.add(i.getArgument(0)); return i.getArgument(0); });
        when(repo.findAllByClientUserIdOrderByGrantedAtDesc("c1")).thenAnswer(i -> List.copyOf(store));
    }

    @Test
    void compWritesAnAdminCompGrantThatFitsThePaymentColumn() {
        var r = service.comp("A@b.com", null, "plan.pro", null, "founder", "admin");
        assertTrue(r.created());
        assertEquals("plan.pro", r.grant().getGrantKey());
        assertTrue(r.grant().getPaymentId().startsWith("admin-comp-"));
        assertTrue(r.grant().getPaymentId().length() <= 36);
        assertNull(r.grant().getExpiresAt());
    }

    @Test
    void compIsIdempotentForAnActiveGrantButRenewsALapsedOne() {
        service.comp("a@b.com", null, "plan.pro", null, null, "admin");
        assertFalse(service.comp("a@b.com", null, "plan.pro", 30, null, "admin").created());
        assertEquals(1, store.size());
        store.get(0).setExpiresAt(Instant.now().minus(1, ChronoUnit.DAYS));
        assertTrue(service.comp("a@b.com", null, "plan.pro", 30, null, "admin").created());
        assertEquals(2, store.size());
    }

    @Test
    void expiryIsSetWhenGiven() {
        var g = service.comp("a@b.com", null, "plan.growth", 10, null, "admin").grant();
        assertTrue(g.getExpiresAt().isAfter(Instant.now().plus(9, ChronoUnit.DAYS)));
    }

    @Test
    void unknownClientAndBadInputAreRejected() {
        assertEquals(404, assertThrows(ResponseStatusException.class,
            () -> service.comp("no@one.com", null, "plan.pro", null, null, "admin")).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
            () -> service.comp("a@b.com", null, "  ", null, null, "admin")).getStatusCode().value());
        assertEquals(400, assertThrows(ResponseStatusException.class,
            () -> service.comp(null, null, "plan.pro", null, null, "admin")).getStatusCode().value());
    }

    @Test
    void revokeDeletesTheGrant() {
        var g = service.comp("a@b.com", null, "plan.pro", null, null, "admin").grant();
        when(repo.findById(g.getId())).thenReturn(Optional.of(g));
        service.revoke(g.getId(), "admin");
        verify(repo).delete(g);
        assertThrows(ResponseStatusException.class, () -> service.revoke("missing", "admin"));
    }
}
