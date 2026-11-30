package ai.genesisbrands.printpartner.gelato;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** {@code genesis.print-partners.gelato.*}. Inert until {@code api-key} is set. */
@Component
@ConfigurationProperties("genesis.print-partners.gelato")
public class GelatoProperties {

    private String apiKey = "";
    /** Sandbox places Gelato draft orders: nothing is produced or charged. */
    private boolean sandbox = true;
    private String baseUrl = "https://order.gelatoapis.com";
    /** Product API host: catalogs, products, colours and sizes. */
    private String productBaseUrl = "https://product.gelatoapis.com";
    /** Shared secret our webhook URL's custom header carries (configured in Gelato's dashboard). */
    private String webhookSecret = "";
    /** Name of the header carrying the secret. // VERIFY against API docs */
    private String webhookHeader = "X-Webhook-Secret";

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public boolean isSandbox() { return sandbox; }
    public void setSandbox(boolean sandbox) { this.sandbox = sandbox; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getProductBaseUrl() { return productBaseUrl; }
    public void setProductBaseUrl(String productBaseUrl) { this.productBaseUrl = productBaseUrl; }
    public String getWebhookSecret() { return webhookSecret; }
    public void setWebhookSecret(String webhookSecret) { this.webhookSecret = webhookSecret; }
    public String getWebhookHeader() { return webhookHeader; }
    public void setWebhookHeader(String webhookHeader) { this.webhookHeader = webhookHeader; }
}
