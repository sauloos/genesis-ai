package ai.genesisbrands.printpartner.gelato;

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
 * Gelato (print on demand, local production in 30+ countries). Inert until
 * {@code genesis.print-partners.gelato.api-key} is set. Sandbox places draft orders.
 * Field names live in {@link GelatoMapping}.
 */
@Component
public class GelatoPartner implements PrintPartner {

    private final GelatoProperties props;
    private final PartnerHttp http;

    @Autowired
    public GelatoPartner(GelatoProperties props) {
        this(props, new PartnerHttp());
    }

    GelatoPartner(GelatoProperties props, PartnerHttp http) {
        this.props = props;
        this.http = http;
    }

    @Override
    public String partnerId() {
        return "gelato";
    }

    @Override
    public String displayName() {
        return "Gelato";
    }

    @Override
    public boolean configured() {
        return props.getApiKey() != null && !props.getApiKey().isBlank();
    }

    @Override
    public boolean sandbox() {
        return props.isSandbox();
    }

    /** Gelato has no per-country capability call short of quoting, so this checks shape only. */
    @Override
    public boolean supports(String templateSku, String country) {
        return configured() && templateSku != null && !templateSku.isBlank()
            && country != null && country.length() == 2;
    }

    @Override
    public PartnerQuote quote(PartnerOrder order) {
        PartnerHttp.Response r = http.postJson(url("/v4/orders:quote"), GelatoMapping.quoteBody(order), headers());
        if (!r.ok()) throw PartnerHttp.failure("Gelato", r);
        return GelatoMapping.parseQuote(r.body(), order);
    }

    @Override
    public PartnerStatus submit(PartnerOrder order) {
        String reference = order.idempotencyKey() != null ? order.idempotencyKey() : order.orderId();
        // Gelato does not deduplicate on orderReferenceId, so look for an earlier attempt first.
        PartnerHttp.Response found = http.postJson(url("/v4/orders:search"), GelatoMapping.searchBody(reference), headers());
        if (found.ok()) {
            JsonNode hit = GelatoMapping.read(found.body()).path("orders").path(0);
            if (!hit.isMissingNode()) return GelatoMapping.parseOrder(hit);
        }
        PartnerHttp.Response r = http.postJson(url("/v4/orders"), GelatoMapping.orderBody(order, props.isSandbox()), headers());
        if (!r.ok()) throw PartnerHttp.failure("Gelato", r);
        return GelatoMapping.parseOrder(GelatoMapping.read(r.body()));
    }

    @Override
    public PartnerStatus status(String partnerRef) {
        PartnerHttp.Response r = http.get(url("/v4/orders/" + partnerRef), headers());
        if (!r.ok()) throw PartnerHttp.failure("Gelato", r);
        return GelatoMapping.parseOrder(GelatoMapping.read(r.body()));
    }

    @Override
    public boolean cancel(String partnerRef) {
        PartnerHttp.Response r = http.postJson(url("/v4/orders/" + partnerRef + ":cancel"), "{}", headers()); // VERIFY against API docs
        if (r.ok()) return true;
        if (r.status() == 400 || r.status() == 409 || r.status() == 422) return false; // too late to cancel
        throw PartnerHttp.failure("Gelato", r);
    }

    @Override
    public Optional<PartnerStatus> parseWebhook(Map<String, String> headers, String body) {
        String expected = props.getWebhookSecret();
        if (expected == null || expected.isBlank()) {
            throw PrintPartnerException.permanent("Gelato webhook secret is not configured");
        }
        String got = headers.entrySet().stream()
            .filter(e -> e.getKey() != null && e.getKey().equalsIgnoreCase(props.getWebhookHeader()))
            .map(Map.Entry::getValue).findFirst().orElse("");
        if (!MessageDigest.isEqual(got.getBytes(StandardCharsets.UTF_8), expected.getBytes(StandardCharsets.UTF_8))) {
            throw PrintPartnerException.permanent("Gelato webhook secret does not match");
        }
        return Optional.ofNullable(GelatoMapping.parseWebhook(GelatoMapping.read(body)));
    }

    private String url(String path) {
        String base = props.getBaseUrl();
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + path;
    }

    private Map<String, String> headers() {
        if (!configured()) throw PrintPartnerException.permanent("Gelato is not configured");
        return Map.of("X-API-KEY", props.getApiKey()); // VERIFY against API docs
    }
}
