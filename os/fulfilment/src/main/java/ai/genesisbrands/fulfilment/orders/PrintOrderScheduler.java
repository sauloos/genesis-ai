package ai.genesisbrands.fulfilment.orders;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * Submits held orders whose cancel window has passed (retries with backoff are driven by
 * {@code holdUntil}, see {@link PrintOrderService}) and polls partners for status as a backstop
 * to webhooks. Safe with several replicas: submission is claimed by a conditional update.
 */
@Slf4j
@Component
public class PrintOrderScheduler {

    private final PrintOrderService service;
    private final long pollEveryMs;
    private Instant lastPoll = Instant.EPOCH;

    public PrintOrderScheduler(PrintOrderService service,
                               @Value("${genesis.fulfilment.orders.status-poll-ms:900000}") long pollEveryMs) {
        this.service = service;
        this.pollEveryMs = pollEveryMs;
    }

    @Scheduled(fixedDelayString = "${genesis.fulfilment.orders.poll-ms:60000}",
        initialDelayString = "${genesis.fulfilment.orders.initial-delay-ms:60000}")
    public void tick() {
        try {
            service.submitDue();
        } catch (RuntimeException e) {
            log.error("Order submission run failed", e);
        }
        Instant now = Instant.now();
        if (Duration.between(lastPoll, now).toMillis() >= pollEveryMs) {
            lastPoll = now;
            try {
                service.pollStatuses();
            } catch (RuntimeException e) {
                log.error("Order status poll failed", e);
            }
        }
    }
}
