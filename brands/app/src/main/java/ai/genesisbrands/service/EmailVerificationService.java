package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.EmailVerification;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EmailVerificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

/**
 * Handles the email-change verification flow.
 * When a client requests an email change, a time-limited token is emailed to the
 * new address. Only after the client clicks the link is the email updated in the database.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private final EmailVerificationRepository verificationRepo;
    private final ClientUserRepository userRepo;
    private final ObjectProvider<JavaMailSender> mail;

    @Value("${genesis.email.from:noreply@genesisbrands.ai}")
    private String from;

    @Value("${genesis.email.base-url:https://www.genesisbrands.ai}")
    private String baseUrl;

    /**
     * Initiates an email change request.
     * Cancels any existing pending verification for this client, then creates a new one
     * and sends a verification email to the new address.
     *
     * @return a map with {@code pending=true} and a user-facing message
     */
    @Transactional
    public Map<String, Object> requestEmailChange(String clientUserId, String newEmail) {
        // Cancel any pending verifications for this user
        verificationRepo.deleteByClientUserIdAndUsedAtIsNull(clientUserId);

        String token = UUID.randomUUID().toString();
        EmailVerification ev = new EmailVerification();
        ev.setClientUserId(clientUserId);
        ev.setPendingEmail(newEmail);
        ev.setToken(token);
        ev.setExpiresAt(Instant.now().plus(24, ChronoUnit.HOURS));
        verificationRepo.save(ev);

        sendEmailVerification(newEmail, token);

        return Map.of(
            "pending", true,
            "message", "Check your email to confirm the change"
        );
    }

    /**
     * Confirms an email change using the token from the verification link.
     * Updates the client's email and marks the token as used.
     *
     * @return a map with {@code success=true}
     * @throws ResponseStatusException 400 if token is invalid/expired
     */
    @Transactional
    public Map<String, Object> confirmEmailChange(String token) {
        EmailVerification ev = verificationRepo.findByTokenAndUsedAtIsNull(token)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Verification link is invalid or has already been used."));

        if (Instant.now().isAfter(ev.getExpiresAt())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Verification link has expired. Please request a new one.");
        }

        ClientUser client = userRepo.findById(ev.getClientUserId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Account not found."));

        String newEmail = ev.getPendingEmail();
        if (userRepo.existsByEmail(newEmail) && !newEmail.equalsIgnoreCase(client.getEmail())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "An account with this email already exists.");
        }

        client.setEmail(newEmail);
        client.setEmailConfirmedAt(Instant.now());   // they just proved they can read it
        userRepo.save(client);

        ev.setUsedAt(Instant.now());
        verificationRepo.save(ev);

        log.info("Email changed for client {} to {}", client.getId(), newEmail);
        return Map.of("success", true);
    }

    /**
     * Sends the verification email to the new address.
     * Never throws — a mail failure must not disrupt the client.
     */
    private void sendEmailVerification(String toEmail, String token) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            log.debug("Email not configured; skipping email verification send to {}", toEmail);
            return;
        }
        try {
            String verifyUrl = baseUrl + "/api/client/account/email/verify?token=" + token;
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(from);
            m.setTo(toEmail);
            m.setSubject("Confirm your new email address");
            m.setText("Hello,\n\n"
                + "You requested to change your Genesis Brands email address to " + toEmail + ".\n\n"
                + "Click the link below to confirm this change. The link expires in 24 hours.\n\n"
                + verifyUrl + "\n\n"
                + "If you did not request this change, you can ignore this email — your account "
                + "will not be affected.\n");
            sender.send(m);
            log.info("Email verification sent to {}", toEmail);
        } catch (RuntimeException e) {
            log.warn("Could not send email verification to {}: {}", toEmail, e.getMessage());
        }
    }
}
