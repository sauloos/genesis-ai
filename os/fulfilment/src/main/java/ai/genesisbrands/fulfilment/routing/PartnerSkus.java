package ai.genesisbrands.fulfilment.routing;

import ai.genesisbrands.fulfilment.PrintTemplate;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Optional;

/** Reads a template's admin-only per-partner SKU map ({@code partnerSkusJson}). */
public final class PartnerSkus {

    private static final ObjectMapper JSON = new ObjectMapper();

    private PartnerSkus() {}

    public static Optional<String> skuFor(PrintTemplate template, String partnerId) {
        if (template == null || template.getPartnerSkusJson() == null || template.getPartnerSkusJson().isBlank()) {
            return Optional.empty();
        }
        try {
            Map<String, String> map = JSON.readValue(template.getPartnerSkusJson(), new TypeReference<Map<String, String>>() {});
            String sku = map.get(partnerId);
            return sku == null || sku.isBlank() ? Optional.empty() : Optional.of(sku);
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
