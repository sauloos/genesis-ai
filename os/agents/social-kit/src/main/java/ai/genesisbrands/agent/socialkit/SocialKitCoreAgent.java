package ai.genesisbrands.agent.socialkit;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs profile avatars, profile covers, and post and story templates for the client's social accounts.
 * The model writes content JSON for fixed per-kind layouts ({@code agents/social-kit/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code social-kit-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class SocialKitCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "social-kit";
    }

    @Override
    public String displayName() {
        return "Social Kit Agent";
    }

    @Override
    public String description() {
        return "Designs profile avatars, profile covers, and post and story templates for the client's social accounts.";
    }

    @Override
    public String icon() {
        return "📱";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/social-kit/generate";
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
        return List.of("profile-avatar", "profile-cover", "post-template", "story-template");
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
