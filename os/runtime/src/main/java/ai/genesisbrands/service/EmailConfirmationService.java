package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.service.mail.EmailLayout;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Non-blocking email confirmation for client accounts. Sign-up sends a link carrying a signed,
 * expiring token (HMAC over user id, expiry and the current email, so changing the address voids
 * old links). Nothing in the product is gated on it; it only feeds the "Email not confirmed" notice.
 * Inert until Spring Mail, a sender address and {@code genesis.auth.email-confirm.secret} are set.
 */
@Slf4j
@Service
public class EmailConfirmationService {

    static final Duration TOKEN_TTL = Duration.ofDays(7);
    static final int MAX_SENDS = 3;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private final ClientUserRepository userRepo;
    private final ObjectProvider<JavaMailSender> mail;
    private final String from;
    private final String secret;
    private final String configuredBaseUrl;
    private final String productName;
    private final Supplier<Instant> clock;
    private final Map<String, ArrayDeque<Instant>> sends = new ConcurrentHashMap<>();

    @Autowired
    public EmailConfirmationService(ClientUserRepository userRepo, ObjectProvider<JavaMailSender> mail,
                                    @Value("${genesis.email.from:${genesis.auth.reset.from:}}") String from,
                                    @Value("${genesis.auth.email-confirm.secret:}") String secret,
                                    @Value("${genesis.auth.email-confirm.base-url:}") String configuredBaseUrl,
                                    @Value("${genesis.product.name:Genesis AI}") String productName) {
        this(userRepo, mail, from, secret, configuredBaseUrl, productName, Instant::now);
    }

    EmailConfirmationService(ClientUserRepository userRepo, ObjectProvider<JavaMailSender> mail, String from,
                             String secret, String configuredBaseUrl, String productName, Supplier<Instant> clock) {
        this.userRepo = userRepo;
        this.mail = mail;
        this.from = from;
        this.secret = secret;
        this.configuredBaseUrl = configuredBaseUrl;
        this.productName = productName;
        this.clock = clock;
    }

    /** Sends the confirmation mail for a new account. Never throws. */
    public void sendConfirmation(ClientUser user, String requestOrigin) {
        try {
            if (user == null || user.emailConfirmed()) return;
            if (secret.isBlank() || from.isBlank()) {
                log.debug("email confirmation not sent: not configured");
                return;
            }
            JavaMailSender sender = mail.getIfAvailable();
            if (sender == null) {
                log.debug("email confirmation not sent: mail not configured");
                return;
            }
            String base = (configuredBaseUrl.isBlank() ? requestOrigin : configuredBaseUrl);
            base = base == null ? "" : base.replaceAll("/+$", "");
            String link = base + "/api/auth/confirm-email?token=" + issue(user);
            EmailLayout.Rendered r = render(user.getName(), link, productName);
            var message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(user.getEmail());
            helper.setSubject(r.subject());
            helper.setText(r.text(), r.html());
            sender.send(message);
        } catch (Exception e) {
            log.warn("Could not send confirmation email: {}", e.getMessage());
        }
    }

    /** The confirmation message; the link is never logged. */
    static EmailLayout.Rendered render(String name, String link, String product) {
        return EmailLayout.render(new EmailLayout.Content(product, "Confirm your email",
            "Confirm this is your email. You can carry on without it.",
            EmailLayout.greeting(name),
            List.of("Please confirm this is your email so we can reach you about your brand. "
                + "You can carry on without confirming. Nothing is blocked."),
            null, null, "Confirm my email", link,
            "If you did not create an account, you can ignore this email."));
    }

    /** Resend on request. False when rate limited; a confirmed account or missing config is a quiet success. */
    public boolean resend(ClientUser user, String requestOrigin) {
        if (user == null || user.emailConfirmed()) return true;
        if (!allow(user.getId())) return false;
        sendConfirmation(user, requestOrigin);
        return true;
    }

    /** Marks the account behind a valid token confirmed. Empty when the token is bad, expired or stale. */
    public Optional<ClientUser> confirm(String token) {
        Optional<ClientUser> user = verify(token);
        user.ifPresent(this::markConfirmed);
        return user;
    }

    public void markConfirmed(ClientUser u) {
        if (u.getEmailConfirmedAt() == null) {
            u.setEmailConfirmedAt(clock.get());
            userRepo.save(u);
        }
    }

    String issue(ClientUser user) {
        long exp = clock.get().plus(TOKEN_TTL).getEpochSecond();
        String uid = Base64.getUrlEncoder().withoutPadding().encodeToString(user.getId().getBytes(StandardCharsets.UTF_8));
        return uid + "." + exp + "." + sign(user.getId(), exp, user.getEmail());
    }

    Optional<ClientUser> verify(String token) {
        if (token == null || secret.isBlank()) return Optional.empty();
        String[] parts = token.split("\\.");
        if (parts.length != 3) return Optional.empty();
        try {
            String uid = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            long exp = Long.parseLong(parts[1]);
            if (exp <= clock.get().getEpochSecond()) return Optional.empty();
            Optional<ClientUser> user = userRepo.findById(uid);
            if (user.isEmpty()) return Optional.empty();
            byte[] expected = sign(uid, exp, user.get().getEmail()).getBytes(StandardCharsets.UTF_8);
            return MessageDigest.isEqual(expected, parts[2].getBytes(StandardCharsets.UTF_8)) ? user : Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private String sign(String uid, long exp, String email) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] sig = mac.doFinal((uid + "|" + exp + "|" + email).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean allow(String key) {
        Instant now = clock.get();
        ArrayDeque<Instant> q = sends.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst().isBefore(now.minus(WINDOW))) q.pollFirst();
            if (q.size() >= MAX_SENDS) return false;
            q.addLast(now);
            return true;
        }
    }
}
