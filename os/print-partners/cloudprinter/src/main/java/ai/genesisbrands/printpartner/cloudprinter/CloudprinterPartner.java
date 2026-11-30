package ai.genesisbrands.printpartner.cloudprinter;

import ai.genesisbrands.platform.print.PartnerHttp;
import ai.genesisbrands.platform.print.PartnerOrder;
import ai.genesisbrands.platform.print.PartnerQuote;
import ai.genesisbrands.platform.print.PartnerStatus;
import ai.genesisbrands.platform.print.PrintPartner;
import ai.genesisbrands.platform.print.PrintPartnerException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Optional;

/**
 * Cloudprinter (print network with production in Europe, US and Asia). Inert until
 * {@code genesis.print-partners.cloudprinter.api-key} is set. The partner reference is our
 * idempotency key, which Cloudprinter treats as the order reference. Field names live in
 * {@link CloudprinterMapping}.
 *
 * <p>Cloudprinter has no draft orders, so sandbox mode (the default) never calls
 * {@code /orders/add}: quotes are real, but submit returns a {@code sandbox:} reference that
 * nothing is produced or charged for, and status/cancel answer for it locally.
 */
@Component
public class CloudprinterPartner implements PrintPartner {

    private static final Map<String, String> HEADERS = Map.of("Accept", "application/json");
    static final String SANDBOX_PREFIX = "sandbox:";

    private final CloudprinterProperties props;
    private final PartnerHttp http;

    @Autowired
    public CloudprinterPartner(CloudprinterProperties props) {
        this(props, new PartnerHttp());
    }

    CloudprinterPartner(CloudprinterProperties props, PartnerHttp http) {
        this.props = props;
        this.http = http;
    }

    @Override
    public String partnerId() {
        return "cloudprinter";
    }

    @Override
    public String displayName() {
        return "Cloudprinter";
    }

    @Override
    public boolean configured() {
        return props.getApiKey() != null && !props.getApiKey().isBlank();
    }

    @Override
    public boolean sandbox() {
        return props.isSandbox();
    }

    @Override
    public boolean supports(String templateSku, String country) {
        return configured() && templateSku != null && !templateSku.isBlank()
            && country != null && country.length() == 2;
    }

    @Override
    public PartnerQuote quote(PartnerOrder order) {
        PartnerHttp.Response r = http.postJson(url("/orders/quote"), CloudprinterMapping.quoteBody(key(), order), HEADERS);
        if (!r.ok()) throw PartnerHttp.failure("Cloudprinter", r);
        return CloudprinterMapping.parseQuote(r.body(), order);
    }

    @Override
    public PartnerStatus submit(PartnerOrder order) {
        String reference = CloudprinterMapping.reference(order);
        if (props.isSandbox()) return PartnerStatus.of(SANDBOX_PREFIX + reference, PartnerStatus.State.RECEIVED);
        PartnerHttp.Response existing = http.postJson(url("/orders/info"), CloudprinterMapping.referenceBody(key(), reference), HEADERS);
        if (existing.ok()) {
            JsonNode info = CloudprinterMapping.read(existing.body());
            if (info.hasNonNull("state") || info.hasNonNull("status")) return CloudprinterMapping.parseInfo(reference, info);
        }
        PartnerHttp.Response r = http.postJson(url("/orders/add"), CloudprinterMapping.addBody(key(), order), HEADERS);
        if (!r.ok()) throw PartnerHttp.failure("Cloudprinter", r);
        return PartnerStatus.of(reference, PartnerStatus.State.RECEIVED);
    }

    @Override
    public PartnerStatus status(String partnerRef) {
        if (partnerRef != null && partnerRef.startsWith(SANDBOX_PREFIX)) {
            return PartnerStatus.of(partnerRef, PartnerStatus.State.RECEIVED);
        }
        PartnerHttp.Response r = http.postJson(url("/orders/info"), CloudprinterMapping.referenceBody(key(), partnerRef), HEADERS);
        if (!r.ok()) throw PartnerHttp.failure("Cloudprinter", r);
        return CloudprinterMapping.parseInfo(partnerRef, CloudprinterMapping.read(r.body()));
    }

    @Override
    public boolean cancel(String partnerRef) {
        if (partnerRef != null && partnerRef.startsWith(SANDBOX_PREFIX)) return true;
        PartnerHttp.Response r = http.postJson(url("/orders/cancel"), CloudprinterMapping.referenceBody(key(), partnerRef), HEADERS);
        if (r.ok()) return true;
        if (r.status() == 400 || r.status() == 409 || r.status() == 422) return false; // too late to cancel
        throw PartnerHttp.failure("Cloudprinter", r);
    }

    @Override
    public boolean listsVariants() {
        return true;
    }

    /** Cloudprinter selects colour by option on one product, so the catalogue argument is unused. */
    @Override
    public java.util.List<ai.genesisbrands.platform.print.PartnerVariant> variants(String sku, String catalogue) {
        if (sku == null || sku.isBlank()) throw PrintPartnerException.permanent("Set this template's Cloudprinter SKU first.");
        PartnerHttp.Response r = http.postJson(url("/products/info"), CloudprinterMapping.referenceBody(key(), sku), HEADERS);
        if (!r.ok()) throw PartnerHttp.failure("Cloudprinter", r);
        return CloudprinterMapping.parseVariants(sku, CloudprinterMapping.read(r.body()));
    }

    @Override
    public Optional<PartnerStatus> parseWebhook(Map<String, String> headers, String body) {
        String expected = props.getWebhookSecret();
        if (expected == null || expected.isBlank()) {
            throw PrintPartnerException.permanent("Cloudprinter webhook secret is not configured");
        }
        JsonNode ev = CloudprinterMapping.read(body);
        String got = headers.entrySet().stream()
            .filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase("X-Webhook-Secret"))
            .map(Map.Entry::getValue).findFirst().orElse(ev.path("apikey").asText(""));
        if (!MessageDigest.isEqual(got.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) {
            throw PrintPartnerException.permanent("Cloudprinter webhook secret does not match");
        }
        return Optional.ofNullable(CloudprinterMapping.parseWebhook(ev));
    }

    private String key() {
        if (!configured()) throw PrintPartnerException.permanent("Cloudprinter is not configured");
        return props.getApiKey();
    }

    private String url(String path) {
        String base = props.getBaseUrl();
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
    }
}
