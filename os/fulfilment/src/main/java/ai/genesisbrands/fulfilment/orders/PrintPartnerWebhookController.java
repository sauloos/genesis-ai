package ai.genesisbrands.fulfilment.orders;

import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintPartnerException;
import ai.genesisbrands.security.ApiKeyExemption;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Where partners report order progress. Public (a partner's servers call it without our API key);
 * the partner module's {@code parseWebhook} is the only authentication, and it rejects anything
 * it cannot verify.
 */
@Slf4j
@RestController
@RequestMapping("/api/public/print-partners")
public class PrintPartnerWebhookController {

    static final String PREFIX = "/api/public/print-partners/";

    private final ObjectProvider<PrintPartner> partners;
    private final PrintOrderService orders;

    public PrintPartnerWebhookController(ObjectProvider<PrintPartner> partners, PrintOrderService orders) {
        this.partners = partners;
        this.orders = orders;
    }

    @PostMapping("/{partnerId}/webhook")
    public ResponseEntity<Void> webhook(@PathVariable String partnerId, @RequestBody String body, HttpServletRequest req) {
        PrintPartner partner = partners.stream().filter(p -> p.partnerId().equals(partnerId)).findFirst().orElse(null);
        if (partner == null || !partner.configured()) return ResponseEntity.notFound().build();
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : Collections.list(req.getHeaderNames())) headers.put(name, req.getHeader(name));
        try {
            Optional<PartnerStatus> st = partner.parseWebhook(headers, body);
            st.ifPresent(s -> orders.applyStatus(partnerId, s));
            return ResponseEntity.ok().build();
        } catch (PrintPartnerException e) {
            log.warn("Rejected {} webhook: {}", partnerId, e.getMessage());
            return ResponseEntity.status(e.retryable() ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.UNAUTHORIZED).build();
        }
    }

    /** Lets partners past the shared X-Api-Key filter; the webhook verifies itself. */
    @Component
    static class Exemption implements ApiKeyExemption {
        @Override
        public boolean exempts(String path) {
            return path.startsWith(PREFIX) && path.endsWith("/webhook");
        }
    }
}
