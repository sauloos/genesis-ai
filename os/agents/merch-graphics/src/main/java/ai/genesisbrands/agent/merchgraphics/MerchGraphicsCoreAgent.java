package ai.genesisbrands.agent.merchgraphics;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs print-ready graphics for apparel fronts and backs, cap embroidery, mug wraps, totes and stickers.
 * The model writes content JSON for fixed per-kind layouts ({@code agents/merch-graphics/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code merch-graphics-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class MerchGraphicsCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "merch-graphics";
    }

    @Override
    public String displayName() {
        return "Merch Graphics Agent";
    }

    @Override
    public String description() {
        return "Designs print-ready graphics for apparel fronts and backs, cap embroidery, mug wraps, totes and stickers.";
    }

    @Override
    public String icon() {
        return "👕";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/merch-graphics/generate";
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
        return List.of("apparel-front", "apparel-back", "cap-embroidery", "mug-wrap", "tote-print", "sticker");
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
