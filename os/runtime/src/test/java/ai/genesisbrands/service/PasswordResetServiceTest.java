package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.PasswordResetToken;
import ai.genesisbrands.repository.ClientSessionRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.PasswordResetTokenRepository;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PasswordResetServiceTest {

    private ClientUserRepository userRepo;
    private PasswordResetTokenRepository tokenRepo;
    private ClientSessionRepository sessionRepo;
    private JavaMailSender sender;
    private final List<PasswordResetToken> store = new ArrayList<>();
    private final List<String> sent = new ArrayList<>();
    private Instant now;
    private ClientUser ada;
    private PasswordResetService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() throws Exception {
        now = Instant.parse("2026-11-29T10:00:00Z");
        userRepo = mock(ClientUserRepository.class);
        tokenRepo = mock(PasswordResetTokenRepository.class);
        sessionRepo = mock(ClientSessionRepository.class);
        sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenAnswer(i -> new MimeMessage(Session.getInstance(new Properties())));
        doAnswer(i -> {
            MimeMessage m = i.getArgument(0);
            m.saveChanges();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            m.writeTo(out);
            sent.add(out.toString());
            return null;
        }).when(sender).send(any(MimeMessage.class));

        ada = new ClientUser();
        ada.setId("u1");
        ada.setEmail("ada@example.com");
        ada.setPasswordHash(new BCryptPasswordEncoder().encode("oldpassword"));
        when(userRepo.findByEmail("ada@example.com")).thenReturn(Optional.of(ada));
        when(userRepo.findById("u1")).thenReturn(Optional.of(ada));
        when(tokenRepo.save(any())).thenAnswer(i -> {
            PasswordResetToken t = i.getArgument(0);
            if (!store.contains(t)) store.add(t);
            return t;
        });
        when(tokenRepo.findByTokenHash(anyString())).thenAnswer(i -> store.stream()
            .filter(t -> t.getTokenHash().equals(i.getArgument(0))).findFirst());
        when(tokenRepo.findByClientUserIdAndUsedFalse("u1")).thenAnswer(i -> store.stream()
            .filter(t -> t.getClientUserId().equals("u1") && !t.isUsed()).toList());
        service = build("noreply@example.com");
    }

    @SuppressWarnings("unchecked")
    private PasswordResetService build(String from) {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        return new PasswordResetService(userRepo, tokenRepo, sessionRepo, provider, from, "", "Acme", () -> now);
    }

    private String emailedToken() {
        Matcher m = Pattern.compile("reset=([A-Za-z0-9_-]+)").matcher(sent.get(sent.size() - 1));
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    @Test
    void request_storesOnlyHashAndEmailsLink() {
        service.requestReset("Ada@Example.com", "1.1.1.1", "https://app.test/");
        assertThat(store).hasSize(1);
        String token = emailedToken();
        assertThat(token).hasSizeGreaterThanOrEqualTo(43);
        PasswordResetToken row = store.get(0);
        assertThat(row.getTokenHash()).isEqualTo(PasswordResetService.hash(token)).isNotEqualTo(token);
        assertThat(row.getExpiresAt()).isEqualTo(now.plus(Duration.ofMinutes(30)));
        assertThat(sent.get(0)).contains("https://app.test/live/login?reset=");
    }

    @Test
    void request_unknownEmail_createsNothingAndSendsNothing() {
        service.requestReset("nobody@example.com", "1.1.1.1", "https://app.test");
        assertThat(store).isEmpty();
        assertThat(sent).isEmpty();
    }

    @Test
    void request_googleOnlyAccount_emailsSignInHintWithoutToken() {
        ada.setPasswordHash(null);
        service.requestReset("ada@example.com", "1.1.1.1", "https://app.test");
        assertThat(store).isEmpty();
        assertThat(sent).hasSize(1);
        assertThat(sent.get(0)).contains("Google").doesNotContain("reset=");
    }

    @Test
    void request_mailNotConfigured_stillCreatesNoErrorAndSendsNothing() {
        PasswordResetService noMail = build("");
        noMail.requestReset("ada@example.com", "1.1.1.1", "https://app.test");
        assertThat(sent).isEmpty();
        verifyNoInteractions(sessionRepo);
    }

    @Test
    void request_rateLimitedPerEmail() {
        for (int i = 0; i < 5; i++) service.requestReset("ada@example.com", "9.9.9." + i, "https://app.test");
        assertThat(store).hasSize(PasswordResetService.MAX_REQUESTS);
        now = now.plus(Duration.ofMinutes(16));
        service.requestReset("ada@example.com", "9.9.9.9", "https://app.test");
        assertThat(store).hasSize(PasswordResetService.MAX_REQUESTS + 1);
    }

    @Test
    void request_rateLimitedPerIp() {
        for (int i = 0; i < 5; i++) service.requestReset("x" + i + "@example.com", "2.2.2.2", "https://app.test");
        // known account from the exhausted IP gets nothing
        service.requestReset("ada@example.com", "2.2.2.2", "https://app.test");
        assertThat(store).isEmpty();
    }

    @Test
    void confirm_changesPasswordMarksUsedAndInvalidatesOthers() {
        service.requestReset("ada@example.com", "a", "https://app.test");
        String first = emailedToken();
        service.requestReset("ada@example.com", "b", "https://app.test");
        String second = emailedToken();
        assertThat(store).hasSize(2);

        service.confirm(first, "brandnewpass");

        assertThat(new BCryptPasswordEncoder().matches("brandnewpass", ada.getPasswordHash())).isTrue();
        assertThat(store).allMatch(PasswordResetToken::isUsed);
        verify(sessionRepo).deleteAllByClientUserId("u1");
        assertThatThrownBy(() -> service.confirm(second, "anotherpass1")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void confirm_isSingleUse() {
        service.requestReset("ada@example.com", "a", "https://app.test");
        String token = emailedToken();
        service.confirm(token, "brandnewpass");
        assertThatThrownBy(() -> service.confirm(token, "brandnewpass2")).hasMessageContaining("invalid or has expired");
    }

    @Test
    void confirm_expiredTokenRejected() {
        service.requestReset("ada@example.com", "a", "https://app.test");
        String token = emailedToken();
        now = now.plus(Duration.ofMinutes(31));
        assertThatThrownBy(() -> service.confirm(token, "brandnewpass")).hasMessageContaining("invalid or has expired");
        assertThat(new BCryptPasswordEncoder().matches("oldpassword", ada.getPasswordHash())).isTrue();
    }

    @Test
    void confirm_unknownTokenAndWeakPasswordRejected() {
        assertThatThrownBy(() -> service.confirm("nope", "brandnewpass")).isInstanceOf(IllegalArgumentException.class);
        service.requestReset("ada@example.com", "a", "https://app.test");
        String token = emailedToken();
        assertThatThrownBy(() -> service.confirm(token, "short")).hasMessageContaining("at least 8");
        assertThat(store.get(0).isUsed()).isFalse();
    }
}
