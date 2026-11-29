package ai.genesisbrands.agent.signage;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs roll-up and vinyl banners, A-frames, window vinyl, foam boards, backdrops, tablecloths and flags.
 * The model writes content JSON for fixed per-kind layouts ({@code agents/signage/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code signage-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class SignageCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "signage";
    }

    @Override
    public String displayName() {
        return "Signage Agent";
    }

    @Override
    public String description() {
        return "Designs roll-up and vinyl banners, A-frames, window vinyl, foam boards, backdrops, tablecloths and flags.";
    }

    @Override
    public String icon() {
        return "🚩";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/signage/generate";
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
        return List.of("rollup-banner", "vinyl-banner", "a-frame", "window-vinyl", "foam-board", "backdrop", "tablecloth", "flag");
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
