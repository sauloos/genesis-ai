package ai.genesisbrands.contacts;

import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class TeamContactsTest {

    private final TeamContactRepository repo = mock(TeamContactRepository.class);
    private final MockEnvironment env = new MockEnvironment();
    private final TeamContactKey alerts = new TeamContactKey() {
        public String key() { return "alerts"; }
        public String label() { return "Alerts"; }
        public String description() { return "d"; }
        public String legacyConfigKey() { return "genesis.engagements.alert-email"; }
    };
    private final TeamContacts contacts = new TeamContacts(repo, env, List.of(new SupportContactKey(), alerts));

    @Test
    void databaseWinsThenTeamContactsConfigThenLegacyConfig() {
        env.setProperty("genesis.engagements.alert-email", "legacy@x.test");
        assertThat(contacts.resolve("alerts")).isEqualTo(new TeamContacts.Resolved("legacy@x.test", TeamContacts.Source.config));

        env.setProperty("genesis.team-contacts.alerts", "cfg@x.test");
        assertThat(contacts.email("alerts")).isEqualTo("cfg@x.test");

        when(repo.findById("alerts")).thenReturn(Optional.of(new TeamContact("alerts", "db@x.test")));
        assertThat(contacts.resolve("alerts")).isEqualTo(new TeamContacts.Resolved("db@x.test", TeamContacts.Source.db));
    }

    @Test
    void nothingSetIsEmptyWithSourceNone() {
        assertThat(contacts.resolve("alerts")).isEqualTo(new TeamContacts.Resolved("", TeamContacts.Source.none));
    }

    @Test
    void supportFallsBackToTheExistingEmailSupportProperty() {
        env.setProperty("genesis.email.support", "help@x.test");
        assertThat(contacts.email("support")).isEqualTo("help@x.test");
    }

    @Test
    void saveValidatesAndBlankClears() {
        assertThatThrownBy(() -> contacts.save("alerts", "not-an-email")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> contacts.save("nope", "a@b.co")).isInstanceOf(IllegalArgumentException.class);
        contacts.save("alerts", " a@b.co, c@d.co ");
        verify(repo).save(argThat(c -> c.getEmail().equals("a@b.co, c@d.co")));
        contacts.save("alerts", "  ");
        verify(repo).deleteById("alerts");
    }

    @Test
    void controllerRejectsBadEmailUnknownKeyAndAnonymous() {
        AdminAuthHelper auth = mock(AdminAuthHelper.class);
        AdminSessionService session = mock(AdminSessionService.class);
        var controller = new TeamContactsController(contacts, auth, session);
        var req = new MockHttpServletRequest();

        assertThat(controller.update("alerts", new TeamContactsController.ContactRequest("a@b.co"), req).getStatusCode().value()).isEqualTo(401);

        when(auth.isAdminRequest(any())).thenReturn(true);
        assertThat(controller.update("alerts", new TeamContactsController.ContactRequest("bad"), req).getStatusCode().value()).isEqualTo(400);
        assertThat(controller.update("zzz", new TeamContactsController.ContactRequest("a@b.co"), req).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.update("alerts", new TeamContactsController.ContactRequest("a@b.co"), req).getStatusCode().value()).isEqualTo(200);
        assertThat(controller.list(req).getBody()).hasSize(2);
    }
}
