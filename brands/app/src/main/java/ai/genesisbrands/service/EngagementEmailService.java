package ai.genesisbrands.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Lifecycle emails for client engagements. Off until Spring Mail is configured:
 * set {@code spring.mail.host} (e.g. Azure Communication Services SMTP endpoint)
 * and optionally {@code genesis.email.from} to activate. Until then every send
 * is a no-op — the engagement pipeline is unaffected.
 */
@Slf4j
@Service
public class EngagementEmailService {

    private final ObjectProvider<JavaMailSender> mail;
    private final String from;
    private final String baseUrl;

    public EngagementEmailService(ObjectProvider<JavaMailSender> mail,
                                   @Value("${genesis.email.from:noreply@genesisbrands.ai}") String from,
                                   @Value("${genesis.email.base-url:https://www.genesisbrands.ai}") String baseUrl) {
        this.mail = mail;
        this.from = from;
        this.baseUrl = baseUrl;
    }

    /**
     * Called when the questionnaire answers are saved and the engagement pipeline starts.
     * Never throws — a mail failure must not disrupt the client journey.
     */
    public void sendJourneyStarted(String toEmail, String toName, String engagementId) {
        if (toEmail == null || toEmail.isBlank()) return;
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            log.debug("Email not configured; skipping journey-started email for engagement {}", engagementId);
            return;
        }
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(from);
            m.setTo(toEmail);
            m.setSubject("Your brand journey has begun");
            String greeting = (toName != null && !toName.isBlank())
                ? "Hello " + toName.trim() + ","
                : "Hello,";
            m.setText(greeting + "\n\n"
                + "Your brand discovery journey has started. We're working on your personalised brand directions — "
                + "Anchored, Evolved, and Disruptive — each grounded in your answers.\n\n"
                + "You can follow progress and view your results here:\n"
                + baseUrl + "/your-brand/" + engagementId + "\n\n"
                + "We'll send you another email as soon as your brand directions are ready.\n");
            sender.send(m);
            log.info("Journey-started email sent to {} for engagement {}", toEmail, engagementId);
        } catch (RuntimeException e) {
            log.warn("Could not send journey-started email to {} for engagement {}: {}",
                toEmail, engagementId, e.getMessage());
        }
    }

    /** Tells the team something needs a person. Inert without Spring Mail and a recipient; never throws. */
    public void sendTeamAlert(String toEmail, String subject, String body) {
        if (toEmail == null || toEmail.isBlank()) return;
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            log.debug("Email not configured; skipping team alert: {}", subject);
            return;
        }
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(from);
            m.setTo(toEmail.trim().split("\\s*,\\s*"));
            m.setSubject(subject);
            m.setText(body);
            sender.send(m);
        } catch (RuntimeException e) {
            log.warn("Could not send team alert '{}': {}", subject, e.getMessage());
        }
    }

    /**
     * Called when the engagement reaches {@code DONE} status.
     * Never throws — a mail failure must not mark the engagement as failed.
     */
    public void sendDirectionsReady(String toEmail, String toName, String engagementId) {
        if (toEmail == null || toEmail.isBlank()) return;
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            log.debug("Email not configured; skipping directions-ready email for engagement {}", engagementId);
            return;
        }
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(from);
            m.setTo(toEmail);
            m.setSubject("Your brand directions are ready");
            String greeting = (toName != null && !toName.isBlank())
                ? "Hello " + toName.trim() + ","
                : "Hello,";
            m.setText(greeting + "\n\n"
                + "Your brand directions are ready to explore.\n\n"
                + "We've developed three creative directions for your brand — Anchored, Evolved, and Disruptive — "
                + "each with its own strategy, copy, visual identity, and brand book.\n\n"
                + "View your brand directions here:\n"
                + baseUrl + "/your-brand/" + engagementId + "\n\n"
                + "Take your time reviewing them, and let us know which direction feels right for your brand.\n");
            sender.send(m);
            log.info("Directions-ready email sent to {} for engagement {}", toEmail, engagementId);
        } catch (RuntimeException e) {
            log.warn("Could not send directions-ready email to {} for engagement {}: {}",
                toEmail, engagementId, e.getMessage());
        }
    }
}
