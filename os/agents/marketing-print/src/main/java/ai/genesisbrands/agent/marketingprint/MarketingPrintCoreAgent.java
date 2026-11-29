package ai.genesisbrands.agent.marketingprint;

import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * GenesisOS asset agent: designs flyers, postcards, posters, brochures, rack cards, vouchers, menus and table tents in the client's brand.
 * The model writes content JSON for fixed per-kind layouts ({@code agents/marketing-print/asset-kinds.yml});
 * os/fulfilment's {@code AssetGenerationService} reviews it with {@code marketing-print-evaluator}, renders it
 * and stores a brand-kit asset. Customers reach it only through the Consultant.
 */
@Component
public class MarketingPrintCoreAgent implements CoreAgent {

    @Override
    public String agentId() {
        return "marketing-print";
    }

    @Override
    public String displayName() {
        return "Marketing Print Agent";
    }

    @Override
    public String description() {
        return "Designs flyers, postcards, posters, brochures, rack cards, vouchers, menus and table tents in the client's brand.";
    }

    @Override
    public String icon() {
        return "📰";
    }

    @Override
    public String testEndpoint() {
        return "/api/playground/assets/marketing-print/generate";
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
        return List.of("flyer", "postcard", "poster", "brochure-trifold", "rack-card", "voucher", "menu", "table-tent");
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
