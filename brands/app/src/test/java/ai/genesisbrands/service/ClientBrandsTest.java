package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A client's engagements grouped into brands by their settled name, and which brand is active. */
class ClientBrandsTest {

    private final EngagementRepository repo = mock(EngagementRepository.class);
    private final ClientUserRepository users = mock(ClientUserRepository.class);
    private final ClientBrands brands = new ClientBrands(repo, users, new ObjectMapper());

    private static Engagement eng(String id, String name, Engagement.Status status, long createdSec) {
        Engagement e = new Engagement();
        e.setId(id);
        e.setClientUserId("u");
        e.setStatus(status);
        e.setCreatedAt(Instant.ofEpochSecond(createdSec));
        if (name != null) e.setBriefsJson("[{\"brand\":{\"name\":\"" + name + "\"}}]");
        return e;
    }

    private void given(Engagement... newestFirst) {
        when(repo.findAllByClientUserIdOrderByCreatedAtDesc("u")).thenReturn(List.of(newestFirst));
    }

    private void picked(String key, long atSec) {
        ClientUser u = new ClientUser();
        u.setId("u");
        u.setActiveWorkspaceId(key);
        u.setActiveWorkspaceAt(Instant.ofEpochSecond(atSec));
        when(users.findById("u")).thenReturn(Optional.of(u));
    }

    @Test
    void repeatRunsOfOneBrandStayOneBrand() {
        given(eng("b2", "Acme  Coffee", Engagement.Status.DONE, 30),
            eng("x", "Northwind", Engagement.Status.DONE, 20),
            eng("b1", "acme coffee", Engagement.Status.DONE, 10));
        List<ClientBrands.Brand> all = brands.brands("u");
        assertThat(all).extracting(ClientBrands.Brand::name).containsExactly("Acme  Coffee", "Northwind");
        assertThat(all.get(0).engagements()).extracting(Engagement::getId).containsExactly("b2", "b1");
    }

    @Test
    void anArchivedEngagementMakesNoBrand() {
        Engagement failed = eng("f", null, Engagement.Status.FAILED, 50);
        failed.setArchivedAt(java.time.Instant.now());
        Engagement unnamed = eng("u1", null, Engagement.Status.DONE, 5);
        unnamed.setArchivedAt(java.time.Instant.now());
        given(failed, eng("n", "Northwind", Engagement.Status.DONE, 30), unnamed);
        assertThat(brands.brands("u")).extracting(ClientBrands.Brand::name).containsExactly("Northwind");
        assertThat(brands.activeEngagements("u")).extracting(Engagement::getId).containsExactly("n");
    }

    @Test
    void theNewestBrandIsActiveUntilTheClientPicks() {
        given(eng("n", "Northwind", Engagement.Status.DONE, 30), eng("a", "Acme", Engagement.Status.DONE, 10));
        assertThat(brands.activeEngagements("u")).extracting(Engagement::getId).containsExactly("n");
        picked("name:acme", 40);
        assertThat(brands.activeEngagements("u")).extracting(Engagement::getId).containsExactly("a");
    }

    @Test
    void aBrandStartedAfterPickingTakesOver() {
        given(eng("new", null, Engagement.Status.RUNNING, 50),
            eng("n", "Northwind", Engagement.Status.DONE, 30), eng("a", "Acme", Engagement.Status.DONE, 10));
        picked("name:acme", 40);
        ClientBrands.Brand active = brands.active("u").orElseThrow();
        assertThat(active.name()).isEqualTo(ClientBrands.NEW_BRAND);
        assertThat(active.inProgress()).isTrue();
    }

    @Test
    void anUnknownPickFallsBackToTheNewest() {
        given(eng("n", "Northwind", Engagement.Status.DONE, 30));
        picked("name:someone-elses", 40);
        assertThat(brands.activeEngagements("u")).extracting(Engagement::getId).containsExactly("n");
    }

    @Test
    void anOldFailedRunWithoutANameIsNotABrand() {
        given(eng("n", "Northwind", Engagement.Status.DONE, 30), eng("f", null, Engagement.Status.FAILED, 10));
        assertThat(brands.brands("u")).hasSize(1);
    }
}
