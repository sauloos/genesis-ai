package ai.genesisbrands.agent.stationery;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs business cards, letterhead, envelopes, compliment slips, notebook covers and folders in the client's brand.
 * The model writes content JSON for fixed per-kind layouts ({@code agents/stationery/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code stationery-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class StationeryCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "stationery";
    }

    @Override
    public String displayName() {
        return "Stationery Agent";
    }

    @Override
    public String description() {
        return "Designs business cards, letterhead, envelopes, compliment slips, notebook covers and folders in the client's brand.";
    }

    @Override
    public String icon() {
        return "📇";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/stationery/generate";
    }

    @Override
    public boolean hasLiveView() {
        return false;
    }

    @Override
    public boolean hasPlaygroundView() {
        return true;
    }

    @Override
    public boolean requiresEngagementContext() {
        return false;
    }

    @Override
    public OutputMode outputMode() {
        return OutputMode.CREATE;
    }

    @Override
    public List<String> producesAssetKinds() {
        return List.of("business-card", "letterhead", "envelope", "compliment-slip", "notebook-cover", "folder");
    }

    @Override
    public boolean defaultAvailableForLiveView() {
        return false;
    }

    @Override
    public boolean defaultAvailableForConsultant() {
        return true;
    }
}
