package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.kits.KitAssetGenerator;
import org.springframework.stereotype.Component;

/**
 * Starter-kit items go through the same pipeline as every other product design (art director,
 * asset agent, proof review), with origin {@link ArtDirection#KIT}. A digital item is stored READY;
 * a draft product's artwork is stored as a DRAFT asset that joins the Brand kit when the client accepts it.
 */
@Component
public class PipelineKitAssetGenerator implements KitAssetGenerator {

    private final AssetGenerationService generation;
    private final ClientAssetRepository assets;

    public PipelineKitAssetGenerator(AssetGenerationService generation, ClientAssetRepository assets) {
        this.generation = generation;
        this.assets = assets;
    }

    @Override
    public String generate(String clientRef, PrintTemplate template, String agentId) {
        if (!generation.canDesign(template)) {
            throw new IllegalStateException("Template " + template.getId() + " cannot be designed");
        }
        AssetGenerationService.AssetResult r = generation.designForTemplate(template, clientRef, null, null, null,
            ArtDirection.of(ArtDirection.KIT));
        if (r.assetId() == null) throw new IllegalStateException("The kit design could not be stored");
        return r.assetId();
    }

    @Override
    public String designDraft(String clientRef, PrintTemplate template) {
        if (!generation.canDesign(template)) return null;
        String id = generate(clientRef, template, template.getProducedBy());
        assets.findByIdAndClientRef(id, clientRef).ifPresent(a -> {
            a.setStage(ClientAsset.STAGE_DRAFT);
            assets.save(a);
        });
        return id;
    }
}
