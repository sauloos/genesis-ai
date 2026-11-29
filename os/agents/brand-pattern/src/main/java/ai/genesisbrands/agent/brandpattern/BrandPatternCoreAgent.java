package ai.genesisbrands.agent.brandpattern;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs the brand's pattern tiles, graphic elements and icon set, which the other asset agents reuse.
 * The model writes content JSON for fixed per-kind layouts ({@code agents/brand-pattern/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code brand-pattern-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class BrandPatternCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "brand-pattern";
    }

    @Override
    public String displayName() {
        return "Brand Pattern Agent";
    }

    @Override
    public String description() {
        return "Designs the brand's pattern tiles, graphic elements and icon set, which the other asset agents reuse.";
    }

    @Override
    public String icon() {
        return "🔷";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/brand-pattern/generate";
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
        return List.of("pattern-tile", "graphic-elements", "icon-set");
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
