package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientUserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The person's name reaches an asset agent's brief from the client's own account. */
class PersonSectionTest {

    private static AssetGenerationService service(String accountName, boolean wired) {
        AssetGenerationService s = new AssetGenerationService(null, null, null, null, null, null, null, null, null, null,
            new com.fasterxml.jackson.databind.ObjectMapper(), "");
        if (wired) {
            ClientUserRepository users = mock(ClientUserRepository.class);
            ClientUser u = new ClientUser();
            u.setId("c1");
            u.setName(accountName);
            when(users.findById("c1")).thenReturn(Optional.of(u));
            when(users.findById("other")).thenReturn(Optional.empty());
            s.setClientUsers(users);
        }
        return s;
    }

    @Test
    void theFullNameOnTheAccountIsInTheBrief() {
        assertThat(service("Saulo  Santos", true).personSection("c1"))
            .contains("# Person").contains("Saulo Santos").contains("first name and surname");
    }

    @Test
    void anUnknownOrMissingNameLeavesTheSectionOut() {
        assertThat(service("Saulo", false).personSection("c1")).isEmpty();
        assertThat(service(null, true).personSection("c1")).isEmpty();
        assertThat(service("  ", true).personSection("c1")).isEmpty();
        assertThat(service("a@b.co", true).personSection("c1")).isEmpty();
        assertThat(service("Saulo Santos", true).personSection("other")).isEmpty();
        assertThat(service("Saulo Santos", true).personSection(null)).isEmpty();
    }
}
