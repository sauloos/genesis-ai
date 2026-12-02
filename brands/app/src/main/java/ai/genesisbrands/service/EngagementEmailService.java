package ai.genesisbrands.service;

import ai.genesisbrands.contacts.TeamContacts;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.service.mail.EmailLayout;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/**
 * Lifecycle emails for client engagements, as HTML with a plain-text alternative (copy in
 * {@link ClientJourneyEmails}, layout in {@link EmailLayout}). Off until Spring Mail is configured:
 * set {@code spring.mail.host} (e.g. Azure Communication Services SMTP endpoint)
 * and optionally {@code genesis.email.from} to activate. Until then every send
 * is a no-op: the engagement pipeline is unaffected.
 */
@Slf4j
@Service
public class EngagementEmailService {

    private final ObjectProvider<JavaMailSender> mail;
    private final ClientUserRepository clientUsers;
    private final String from;
    private final String baseUrl;
    private final String progressPath;
    private static final String DEFAULT_SUPPORT = "support@genesisbrands.ai";
    private final TeamContacts contacts;

    public EngagementEmailService(ObjectProvider<JavaMailSender> mail, ClientUserRepository clientUsers,
                                   @Value("${genesis.email.from:noreply@genesisbrands.ai}") String from,
                                   @Value("${genesis.email.base-url:https://www.genesisbrands.ai}") String baseUrl,
                                   @Value("${genesis.email.progress-path:/live/home}") String progressPath,
                                   TeamContacts contacts) {
        this.mail = mail;
        this.clientUsers = clientUsers;
        this.from = from;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.progressPath = progressPath;
        this.contacts = contacts;
    }

    /** Read per send so an admin change applies at once. */
    private String supportEmail() {
        String s = contacts.email("support");
        return s == null || s.isBlank() ? DEFAULT_SUPPORT : s;
    }

    /**
     * Called when the questionnaire answers are saved and the engagement pipeline starts.
     * Never throws: a mail failure must not disrupt the client journey.
     */
    public void sendJourneyStarted(String toEmail, String toName, String engagementId) {
        send(toEmail, "journey-started", engagementId, ClientJourneyEmails.journeyStarted(toName, progressUrl()));
    }

    /**
     * Called when the engagement reaches {@code DONE}. {@code tagline}/{@code taglineDirection} (nullable)
     * are the suggested direction's tagline. Never throws.
     */
    public void sendDirectionsReady(String toEmail, String toName, String engagementId,
                                    String tagline, String taglineDirection) {
        send(toEmail, "directions-ready", engagementId,
            ClientJourneyEmails.directionsReady(toName, tagline, taglineDirection, baseUrl + "/live/home?choose=1"));
    }

    /** A run passed twice its estimate. Resolves the client's address from the engagement. Never throws. */
    public void sendTakingLonger(Engagement e) {
        String[] c = contactOf(e);
        if (c == null) return;
        send(c[0], "taking-longer", e.getId(), ClientJourneyEmails.takingLonger(c[1], progressUrl()));
    }

    /** A person is finishing the run by hand. There is no retry for the client. Never throws. */
    public void sendRunProblem(Engagement e) {
        String[] c = contactOf(e);
        if (c == null) return;
        send(c[0], "run-problem", e.getId(), ClientJourneyEmails.problem(c[1], "mailto:" + supportEmail()));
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

    private String progressUrl() {
        return baseUrl + progressPath;
    }

    /** {email, name} from the engagement, falling back to the client account; null when there is none. */
    private String[] contactOf(Engagement e) {
        String email = e.getClientEmail();
        String name = e.getClientName();
        if ((email == null || email.isBlank()) && e.getClientUserId() != null) {
            try {
                var user = clientUsers.findById(e.getClientUserId());
                if (user.isPresent()) {
                    email = user.get().getEmail();
                    name = user.get().getName();
                }
            } catch (RuntimeException ex) {
                log.warn("Could not look up the client for engagement {}: {}", e.getId(), ex.getMessage());
            }
        }
        return email == null || email.isBlank() ? null : new String[] {email, name};
    }

    private void send(String toEmail, String kind, String engagementId, EmailLayout.Rendered r) {
        if (toEmail == null || toEmail.isBlank()) return;
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null) {
            log.debug("Email not configured; skipping {} email for engagement {}", kind, engagementId);
            return;
        }
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(from);
            helper.setTo(toEmail);
            helper.setSubject(r.subject());
            helper.setText(r.text(), r.html());
            sender.send(message);
            log.info("{} email sent for engagement {}", kind, engagementId);
        } catch (Exception ex) {
            log.warn("Could not send {} email for engagement {}: {}", kind, engagementId, ex.getMessage());
        }
    }
}
