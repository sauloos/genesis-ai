package ai.genesisbrands.fulfilment.resources;

import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientBrandProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The client's brand as the generic {@code brandTokens} map a {@code LayoutRenderer} takes
 * (same keys as the engine's token map: name, tagline, primary, secondary, accent, neutral,
 * paper, headingFont, bodyFont, logoSvg, logoUrl). Resolved server-side per call from the core
 * {@link ClientBrandProvider}; nothing in a request ever supplies it. Empty without a provider
 * or a brand, so the renderer falls back to its own defaults.
 */
@Component
public class ResourceBrandTokens {

    private static final List<String> ROLES = List.of("primary", "secondary", "accent", "neutral");

    private final ObjectProvider<ClientBrandProvider> provider;

    public ResourceBrandTokens(ObjectProvider<ClientBrandProvider> provider) {
        this.provider = provider;
    }

    public Map<String, Object> forClient(String clientRef) {
        ClientBrandProvider p = provider.getIfAvailable();
        if (p == null || clientRef == null || clientRef.isBlank()) return Map.of();
        return p.brandFor(clientRef).map(ResourceBrandTokens::toMap).orElse(Map.of());
    }

    static Map<String, Object> toMap(ClientBrand b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", b.name());
        m.put("tagline", b.tagline());
        Map<String, String> roles = new LinkedHashMap<>();
        List<String> rest = new ArrayList<>();
        for (ClientBrand.Swatch s : b.palette()) {
            if (s == null || s.hex() == null) continue;
            String role = s.role() == null ? "" : s.role().trim().toLowerCase(Locale.ROOT);
            if ((ROLES.contains(role) || role.equals("paper")) && !roles.containsKey(role)) roles.put(role, s.hex());
            else rest.add(s.hex());
        }
        for (String role : ROLES) {
            if (!roles.containsKey(role) && !rest.isEmpty()) roles.put(role, rest.remove(0));
        }
        roles.forEach(m::put);
        m.put("headingFont", b.headingFont());
        m.put("bodyFont", b.bodyFont());
        if (b.logoSvg() != null) m.put("logoSvg", b.logoSvg());
        if (b.logoUrl() != null) m.put("logoUrl", b.logoUrl());
        return m;
    }
}
