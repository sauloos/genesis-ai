package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.fulfilment.PrintOrder;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientUserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * Emails the client about their order. Off until the app configures outbound mail
 * ({@code spring.mail.host} and {@code genesis.fulfilment.notify.from}); until then it only logs.
 * Never throws: a failed email must not fail the order. Messages never name a print partner.
 */
@Slf4j
@Service
public class OrderNotifier {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy 'at' HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final ObjectProvider<JavaMailSender> mail;
    private final ObjectProvider<ClientUserRepository> users;
    private final String from;
    private final String ordersUrl;

    public OrderNotifier(ObjectProvider<JavaMailSender> mail, ObjectProvider<ClientUserRepository> users,
                         @Value("${genesis.fulfilment.notify.from:}") String from,
                         @Value("${genesis.fulfilment.notify.orders-url:}") String ordersUrl) {
        this.mail = mail;
        this.users = users;
        this.from = from;
        this.ordersUrl = ordersUrl;
    }

    public boolean enabled() {
        return mail.getIfAvailable() != null && !from.isBlank();
    }

    public void confirmed(PrintOrder order, String fallbackEmail) {
        confirmed(order, fallbackEmail, null);
    }

    /** As {@link #confirmed(PrintOrder, String)}; {@code viaConnector} names the connector key that placed the order, so the client can spot one they did not expect. */
    public void confirmed(PrintOrder order, String fallbackEmail, String viaConnector) {
        send(order, fallbackEmail, "Your order is confirmed",
            "Thank you, your order is confirmed.\n\n"
                + (viaConnector == null ? "" : "It was placed through your connector key '" + viaConnector
                    + "'. If you did not expect this, cancel it below and revoke the key in your account.\n\n")
                + "You can cancel it until "
                + (order.getHoldUntil() == null ? "shortly" : WHEN.format(order.getHoldUntil()))
                + ". After that it goes to production and cannot be changed.\n");
    }

    public void shipped(PrintOrder order, String fallbackEmail) {
        send(order, fallbackEmail, "Your order has shipped", "Good news, your order is on its way.\n");
    }

    private void send(PrintOrder order, String fallbackEmail, String subject, String text) {
        JavaMailSender sender = mail.getIfAvailable();
        if (sender == null || from.isBlank()) {
            log.debug("Order email not configured; skipped '{}' for order {}", subject, order.getId());
            return;
        }
        try {
            String to = users.stream().findFirst()
                .flatMap(r -> r.findById(order.getClientRef())).map(ClientUser::getEmail).orElse(fallbackEmail);
            if (to == null || to.isBlank()) return;
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(from);
            m.setTo(to);
            m.setSubject(subject);
            StringBuilder body = new StringBuilder("Hello,\n\n").append(text);
            body.append("\nOrder total: ").append(order.getTotal()).append(' ').append(order.getCurrency()).append('\n');
            if (order.getCreditApplied() != null && order.getCreditApplied().signum() > 0) {
                body.append("Paid from your print credit: ").append(order.getCreditApplied()).append(' ').append(order.getCurrency()).append('\n');
            }
            if (!ordersUrl.isBlank()) body.append("\nSee your orders: ").append(ordersUrl).append('\n');
            m.setText(body.toString());
            sender.send(m);
        } catch (RuntimeException e) {
            log.warn("Could not send order email for {}: {}", order.getId(), e.getMessage());
        }
    }
}
