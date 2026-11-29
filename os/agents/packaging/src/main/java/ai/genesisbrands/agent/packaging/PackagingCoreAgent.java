package ai.genesisbrands.agent.packaging;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs product and roll labels, mailer box artwork, tissue and tape patterns, thank-you cards and hang tags.
 * The model writes content JSON for fixed per-kind layouts ({@code agents/packaging/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code packaging-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class PackagingCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "packaging";
    }

    @Override
    public String displayName() {
        return "Packaging Agent";
    }

    @Override
    public String description() {
        return "Designs product and roll labels, mailer box artwork, tissue and tape patterns, thank-you cards and hang tags.";
    }

    @Override
    public String icon() {
        return "📦";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/packaging/generate";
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
        return List.of("product-label", "roll-label", "mailer-box-dieline", "tissue-pattern", "tape", "thank-you-card", "hang-tag");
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
