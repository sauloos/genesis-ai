package ai.genesisbrands.agent.officetemplates;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs presentation, invoice, quote and document templates, email signatures and video-call backgrounds (PDF and HTML).
 * The model writes content JSON for fixed per-kind layouts ({@code agents/office-templates/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code office-templates-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class OfficeTemplatesCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "office-templates";
    }

    @Override
    public String displayName() {
        return "Office Templates Agent";
    }

    @Override
    public String description() {
        return "Designs presentation, invoice, quote and document templates, email signatures and video-call backgrounds (PDF and HTML).";
    }

    @Override
    public String icon() {
        return "💼";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/office-templates/generate";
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
        return List.of("presentation-template", "invoice-template", "quote-template", "doc-template", "email-signature", "video-background");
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
