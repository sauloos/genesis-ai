package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.PasswordResetToken;
import ai.genesisbrands.repository.ClientSessionRepository;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.PasswordResetTokenRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Password reset for client accounts. Requests never reveal whether an account exists. The
 * emailed token is random, single-use and stored only as a SHA-256 hash. Email goes through
 * Spring Mail and is inert until {@code spring.mail.host} and {@code genesis.auth.reset.from}
 * are set.
 */
@Slf4j
@Service
public class PasswordResetService {

    public static final int MIN_PASSWORD_LENGTH = 8;
    static final Duration TOKEN_TTL = Duration.ofMinutes(30);
    static final int MAX_REQUESTS = 3;
    static final Duration WINDOW = Duration.ofMinutes(15);

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder();

    private final ClientUserRepository userRepo;
    private final PasswordResetTokenRepository tokenRepo;
    private final ClientSessionRepository sessionRepo;
    private final ObjectProvider<JavaMailSender> mail;
    private final String from;
    private final String configuredBaseUrl;
    private final String productName;
    private final Supplier<Instant> clock;

    private final Map<String, ArrayDeque<Instant>> attempts = new ConcurrentHashMap<>();

    @Autowired
    public PasswordResetService(ClientUserRepository userRepo, PasswordResetTokenRepository tokenRepo,
                                ClientSessionRepository sessionRepo, ObjectProvider<JavaMailSender> mail,
                                @Value("${genesis.auth.reset.from:}") String from,
                                @Value("${genesis.auth.reset.base-url:}") String configuredBaseUrl,
                                @Value("${genesis.product.name:Genesis Brands}") String productName) {
        this(userRepo, tokenRepo, sessionRepo, mail, from, configuredBaseUrl, productName, Instant::now);
    }

    PasswordResetService(ClientUserRepository userRepo, PasswordResetTokenRepository tokenRepo,
                         ClientSessionRepository sessionRepo, ObjectProvider<JavaMailSender> mail,
                         String from, String configuredBaseUrl, String productName, Supplier<Instant> clock) {
        this.userRepo = userRepo;
        this.tokenRepo = tokenRepo;
        this.sessionRepo = sessionRepo;
        this.mail = mail;
        this.from = from;
        this.configuredBaseUrl = configuredBaseUrl;
        this.productName = productName;
        this.clock = clock;
    }

    /** Always returns normally: callers answer the same way whatever happened here. */
    @Transactional
    public void requestReset(String email, String ip, String requestOrigin) {
        if (email == null || email.isBlank()) return;
        String normalized = email.trim().toLowerCase();
        // Both limits are charged on every request so the limit itself reveals nothing.
        boolean emailOk = allow("e:" + normalized);
        boolean ipOk = allow("i:" + (ip == null ? "unknown" : ip));
        if (!emailOk || !ipOk) {
            log.info("password reset request rate limited");
            return;
        }
        ClientUser user = userRepo.findByEmail(normalized).orElse(null);
        if (user == null) return;
        String base = configuredBaseUrl.isBlank() ? requestOrigin : configuredBaseUrl;
        base = base == null ? "" : base.replaceAll("/+$", "");
        if (user.getPasswordHash() == null) {
            send(user, null, base);   // Google-only account: tell them to use Google
            return;
        }
        String token = newToken();
        PasswordResetToken row = new PasswordResetToken();
        row.setId(UUID.randomUUID().toString());
        row.setClientUserId(user.getId());
        row.setTokenHash(hash(token));
        row.setExpiresAt(clock.get().plus(TOKEN_TTL));
        tokenRepo.save(row);
        send(user, base + "/live/login?reset=" + token, base);
    }

    /** @throws IllegalArgumentException with a customer-readable message when the reset fails. */
    @Transactional
    public void confirm(String token, String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw new IllegalArgumentException("Password must be at least " + MIN_PASSWORD_LENGTH + " characters.");
        }
        String invalid = "This reset link is invalid or has expired. Please ask for a new one.";
        PasswordResetToken row = token == null || token.isBlank() ? null
            : tokenRepo.findByTokenHash(hash(token)).orElse(null);
        if (row == null || row.isUsed() || !row.getExpiresAt().isAfter(clock.get())) {
            throw new IllegalArgumentException(invalid);
        }
        ClientUser user = userRepo.findById(row.getClientUserId())
            .orElseThrow(() -> new IllegalArgumentException(invalid));
        row.setUsed(true);
        tokenRepo.save(row);
        for (PasswordResetToken other : tokenRepo.findByClientUserIdAndUsedFalse(user.getId())) {
            other.setUsed(true);
            tokenRepo.save(other);
        }
        user.setPasswordHash(ENCODER.encode(password));
        userRepo.save(user);
        sessionRepo.deleteAllByClientUserId(user.getId());   // sign out everywhere
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private boolean allow(String key) {
        Instant now = clock.get();
        ArrayDeque<Instant> q = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst().isBefore(now.minus(WINDOW))) q.pollFirst();
            if (q.size() >= MAX_REQUESTS) return false;
            q.addLast(now);
            return true;
        }
    }

    /** link == null means a Google-only account. Never throws and never logs the link. */
    private void send(ClientUser user, String link, String base) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null || from.isBlank()) {
            log.info("password reset email not sent: mail not configured");
            return;
        }
        try {
            String name = user.getName() == null || user.getName().isBlank() ? "" : " " + user.getName().trim();
            String product = HtmlUtils.htmlEscape(productName);
            String text;
            String html;
            if (link == null) {
                String signIn = base + "/live/login";
                text = "Hello" + name + ",\n\nSomeone asked to reset the password for this email address. "
                    + "Your " + productName + " account uses Google to sign in, so it has no password to reset.\n\n"
                    + "Sign in with Google here: " + signIn + "\n\nIf this wasn't you, you can ignore this email.\n";
                html = "<p>Hello" + HtmlUtils.htmlEscape(name) + ",</p><p>Someone asked to reset the password for this email address. "
                    + "Your " + product + " account uses Google to sign in, so it has no password to reset.</p>"
                    + "<p><a href=\"" + HtmlUtils.htmlEscape(signIn) + "\">Sign in with Google</a></p>"
                    + "<p>If this wasn't you, you can ignore this email.</p>";
            } else {
                text = "Hello" + name + ",\n\nUse this link to set a new " + productName + " password. "
                    + "It expires in 30 minutes and works once:\n\n" + link
                    + "\n\nIf you didn't ask for this, you can ignore this email. Your password won't change.\n";
                html = "<p>Hello" + HtmlUtils.htmlEscape(name) + ",</p><p>Use this link to set a new "
                    + product + " password. It expires in 30 minutes and works once.</p>"
                    + "<p><a href=\"" + HtmlUtils.htmlEscape(link) + "\">Set a new password</a></p>"
                    + "<p>If you didn't ask for this, you can ignore this email. Your password won't change.</p>";
            }
            var message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(user.getEmail());
            helper.setSubject(link == null ? "Signing in to " + productName : "Reset your " + productName + " password");
            helper.setText(text, html);
            sender.send(message);
        } catch (Exception e) {
            log.warn("Could not send password reset email: {}", e.getClass().getSimpleName());
        }
    }
}
