package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.kits.KitAssetGenerator;
import ai.genesisbrands.fulfilment.render.AssetKindCatalog;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Starter-kit items go through the same pipeline as every other product design (art director,
 * asset agent, proof review), with origin {@link ArtDirection#KIT}. A digital item is stored READY;
 * a draft product's artwork is stored as a DRAFT asset that joins the Brand kit when the client accepts it.
 */
@Component
public class PipelineKitAssetGenerator implements KitAssetGenerator {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PipelineKitAssetGenerator.class);

    private final AssetGenerationService generation;
    private final ClientAssetRepository assets;
    private final AssetKindCatalog kinds;

    public PipelineKitAssetGenerator(AssetGenerationService generation, ClientAssetRepository assets,
                                     AssetKindCatalog kinds) {
        this.generation = generation;
        this.assets = assets;
        this.kinds = kinds;
    }

    @Override
    public String generate(String clientRef, PrintTemplate template, String agentId) {
        // A digital item with no layout of its own that its agent splits into several pieces (the
        // social posts: 4 posts + 2 stories) is made piece by piece; one design would yield one post.
        boolean ownSpec = template.getPrintSpecJson() != null && !template.getPrintSpecJson().isBlank();
        if (!ownSpec && kitTotal(agentId, template) > 1) return digitalPieces(clientRef, template, agentId);
        if (!generation.canDesign(template)) return digitalPieces(clientRef, template, agentId);
        AssetGenerationService.AssetResult r = generation.designForTemplate(template, clientRef, null, null, null,
            ArtDirection.of(ArtDirection.KIT));
        if (r.assetId() == null) throw new IllegalStateException("The kit design could not be stored");
        return r.assetId();
    }

    private int kitTotal(String agentId, PrintTemplate template) {
        return kinds.kitPieces(agentId, template.getAssetKind(), template.getName()).stream()
            .mapToInt(AssetKindCatalog.KitPiece::count).sum();
    }

    /**
     * A digital catalogue item with no layout of its own (an email signature, a social kit) is made
     * of the pieces its agent declares for it ({@code kit:} in asset-kinds.yml), each on that kind's
     * own default layout. Every piece lands in the Brand kit; the first one's id is returned. A piece
     * that fails is skipped; the item fails only when none was made.
     */
    private String digitalPieces(String clientRef, PrintTemplate template, String agentId) {
        List<AssetKindCatalog.KitPiece> pieces = kinds.kitPieces(agentId, template.getAssetKind(), template.getName());
        if (pieces.isEmpty()) {
            throw new IllegalStateException("Template " + template.getId() + " has no print spec, and "
                + (template.getAssetKind() == null || template.getAssetKind().isBlank()
                    ? "no kind (set the template's kind or print spec)"
                    : "its kind " + template.getAssetKind() + " is not a kind agent " + agentId
                        + " makes or declares kit pieces for (set the template's print spec or kind)"));
        }
        int total = pieces.stream().mapToInt(AssetKindCatalog.KitPiece::count).sum();
        String first = null;
        RuntimeException last = null;
        int n = 0;
        for (AssetKindCatalog.KitPiece p : pieces) {
            for (int i = 1; i <= p.count(); i++) {
                n++;
                String hints = total == 1 ? null
                    : "Piece " + n + " of " + total + " in the client's " + template.getName()
                        + (p.count() > 1 ? "; make it clearly different from the other " + p.kind().label() + "s" : "") + ".";
                try {
                    AssetGenerationService.AssetResult r = generation.generate(new AssetGenerationService.AssetRequest(
                        agentId, p.kind().id(), null, clientRef, hints, null, null, true, false, ArtDirection.of(ArtDirection.KIT)));
                    if (r.assetId() != null && first == null) first = r.assetId();
                } catch (RuntimeException e) {
                    last = e;
                    log.warn("Kit piece {} for {} failed: {}", p.kind().id(), template.getName(), e.getMessage());
                }
            }
        }
        if (first == null) throw last != null ? last : new IllegalStateException("The kit pieces could not be stored");
        return first;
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
