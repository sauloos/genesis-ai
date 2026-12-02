package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.service.mail.EmailLayout;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class EmailConfirmationServiceTest {

    private ClientUserRepository repo;
    private ObjectProvider<JavaMailSender> mail;
    private JavaMailSender sender;
    private AtomicReference<Instant> now;
    private EmailConfirmationService service;
    private ClientUser user;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repo = mock(ClientUserRepository.class);
        mail = mock(ObjectProvider.class);
        sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));
        when(mail.getIfAvailable()).thenReturn(sender);
        now = new AtomicReference<>(Instant.parse("2026-12-01T10:00:00Z"));
        service = new EmailConfirmationService(repo, mail, "noreply@x.test", "s3cret", "https://app.test", "Genesis Brands", now::get);
        user = new ClientUser();
        user.setId("u1");
        user.setEmail("maya@example.com");
        user.setName("Maya");
        when(repo.findById("u1")).thenReturn(Optional.of(user));
    }

    @Test
    void validTokenConfirmsTheAccount() {
        String token = service.issue(user);
        assertThat(service.confirm(token)).isPresent();
        assertThat(user.getEmailConfirmedAt()).isEqualTo(now.get());
        assertThat(user.emailConfirmed()).isTrue();
        verify(repo).save(user);
    }

    @Test
    void expiredTokenIsRejected() {
        String token = service.issue(user);
        now.set(now.get().plus(EmailConfirmationService.TOKEN_TTL).plusSeconds(1));
        assertThat(service.confirm(token)).isEmpty();
        assertThat(user.getEmailConfirmedAt()).isNull();
    }

    @Test
    void tamperedOrForeignTokensAreRejected() {
        String token = service.issue(user);
        String[] p = token.split("\\.");
        assertThat(service.verify(p[0] + "." + (Long.parseLong(p[1]) + 100) + "." + p[2])).isEmpty();
        assertThat(service.verify(p[0] + "." + p[1] + ".AAAA")).isEmpty();
        assertThat(service.verify("garbage")).isEmpty();
        assertThat(service.verify(null)).isEmpty();
        EmailConfirmationService other = new EmailConfirmationService(repo, mail, "a@b.test", "different", "", "X", now::get);
        assertThat(other.verify(token)).isEmpty();
    }

    @Test
    void changingTheEmailVoidsOldLinks() {
        String token = service.issue(user);
        user.setEmail("new@example.com");
        assertThat(service.verify(token)).isEmpty();
    }

    @Test
    void blankSecretVerifiesNothing() {
        EmailConfirmationService off = new EmailConfirmationService(repo, mail, "a@b.test", "", "", "X", now::get);
        assertThat(off.verify(service.issue(user))).isEmpty();
    }

    @Test
    void googleAccountsCountAsConfirmed() {
        user.setGoogleSub("sub");
        assertThat(user.emailConfirmed()).isTrue();
        service.sendConfirmation(user, "https://o.test");
        verifyNoInteractions(sender);
    }

    @Test
    void resendIsRateLimited() {
        for (int i = 0; i < EmailConfirmationService.MAX_SENDS; i++) assertThat(service.resend(user, "https://o.test")).isTrue();
        assertThat(service.resend(user, "https://o.test")).isFalse();
        verify(sender, times(EmailConfirmationService.MAX_SENDS)).send(any(MimeMessage.class));
        now.set(now.get().plus(EmailConfirmationService.WINDOW).plusSeconds(1));
        assertThat(service.resend(user, "https://o.test")).isTrue();
    }

    @Test
    void inertWithoutMail() {
        when(mail.getIfAvailable()).thenReturn(null);
        service.sendConfirmation(user, "https://o.test");
        verifyNoInteractions(sender);
    }

    @Test
    void messageHasHtmlAndTextWithTheLink() {
        EmailLayout.Rendered r = EmailConfirmationService.render("Maya <b>", "https://x.test/c?token=a.b.c", "Genesis Brands");
        assertThat(r.html()).contains("Confirm my email", "https://x.test/c?token=a.b.c", "Hello Maya &lt;b&gt;,");
        assertThat(r.text()).contains("https://x.test/c?token=a.b.c").doesNotContain("<html").doesNotContain("<p");
    }
}
