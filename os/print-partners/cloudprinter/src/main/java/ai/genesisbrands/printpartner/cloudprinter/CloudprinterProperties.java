package ai.genesisbrands.printpartner.cloudprinter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** {@code genesis.print-partners.cloudprinter.*}. Inert until {@code api-key} is set. */
@Component
@ConfigurationProperties("genesis.print-partners.cloudprinter")
public class CloudprinterProperties {

    private String apiKey = "";
    /** Informational: Cloudprinter has no separate host, a test key makes the difference. // VERIFY against API docs */
    private boolean sandbox = true;
    private String baseUrl = "https://api.cloudprinter.com/cloudcore/1.0";
    /** Shared secret a webhook must carry (header {@code X-Webhook-Secret} or body field {@code apikey}). */
    private String webhookSecret = "";

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public boolean isSandbox() { return sandbox; }
    public void setSandbox(boolean sandbox) { this.sandbox = sandbox; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getWebhookSecret() { return webhookSecret; }
    public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
}
