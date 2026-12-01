package ai.genesisbrands.printpartner.printify;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code genesis.print-partners.printify.*}. Inert until {@code api-key} (a Printify personal
 * access token) is set.
 */
@Component
@ConfigurationProperties("genesis.print-partners.printify")
public class PrintifyProperties {

    private String apiKey = "";
    /** The Printify shop orders go to; blank = the account's only shop. */
    private String shopId = "";
    /**
     * Printify has no sandbox. In sandbox mode (the default) quotes, catalogue and status reads are
     * real, but submit never creates an order: it returns a {@code sandbox:} reference.
     */
    private boolean sandbox = true;
    private String baseUrl = "https://api.printify.com/v1";
    /** Printify requires a User-Agent on every call. */
    private String userAgent = "genesis-print-client";

    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public String getShopId() { return shopId; }
    public void setShopId(String shopId) { this.shopId = shopId; }
    public boolean isSandbox() { return sandbox; }
    public void setSandbox(boolean sandbox) { this.sandbox = sandbox; }
    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getUserAgent() { return userAgent; }
    public void setUserAgent(String userAgent) { this.userAgent = userAgent; }
}
