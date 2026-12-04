package ai.genesisbrands.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * "Your creative director" on Home's "What's next": a chat with the Consultant, offered once the
 * client has a brand for it to know and may use it. The button opens the chat in the page's
 * drawer ({@code consultant.open} on the page bus); without a dock on the page it does nothing
 * harmful, it follows the link to Home, where the dock is.
 */
@Component
public class ConsultantNextStep implements ClientNextStepProvider {

    static final String AGENT_ID = "consultant";
    static final int PRIORITY = 30;

    private final ObjectProvider<AgentCatalogService> catalog;
    private final ObjectProvider<ConsultantAccessGuard> access;
    private final ObjectProvider<ClientBrandProvider> brands;

    public ConsultantNextStep(ObjectProvider<AgentCatalogService> catalog, ObjectProvider<ConsultantAccessGuard> access,
                              ObjectProvider<ClientBrandProvider> brands) {
        this.catalog = catalog;
        this.access = access;
        this.brands = brands;
    }

    @Override
    public List<ClientNextStep> nextSteps(String clientUserId) {
        AgentCatalogService c = catalog.getIfAvailable();
        if (c == null || !c.isAvailableForLiveView(AGENT_ID)) return List.of();
        ConsultantAccessGuard guard = access.getIfAvailable();
        if (guard != null && !guard.allowed(clientUserId)) return List.of();
        ClientBrandProvider b = brands.getIfAvailable();
        if (b != null && b.brandFor(clientUserId).isEmpty()) return List.of();
        return List.of(new ClientNextStep("consultant", "Plan your next launch",
            "Talk through a launch, a new product name or a campaign idea. It knows your brand, your words and your colours.",
            PRIORITY, "Start a chat", "/live/home", "consultant", "Your creative director", null, "consultant.open"));
    }
}
