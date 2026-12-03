package ai.genesisbrands.fulfilment.kits;

import ai.genesisbrands.fulfilment.PrintTemplate;

/**
 * Optional bean that turns a DIGITAL starter-kit item into a stored asset. Stream E's
 * {@code AssetGenerationService} (or an adapter over it) implements this; {@link StarterKitServiceImpl}
 * asks for it as optional, so the kit logic works and records pending jobs without it.
 * <p>
 * Implementations run the asset agent with the client's own brand context, resolved server-side
 * from {@code clientRef}, and store the result as a READY {@code ClientAsset} through
 * {@code ClientAssetStore}. Core passes only the client, template and agent.
 */
public interface KitAssetGenerator {

    /**
     * Generates one asset.
     *
     * @param clientRef the client the kit was applied to
     * @param template  the item's template
     * @param agentId   the asset agent to run (the item's override, else the template's {@code producedBy})
     * @return the id of the stored {@code ClientAsset}
     * @throws Exception when generation fails; the application row is marked FAILED and retried later
     */
    String generate(String clientRef, PrintTemplate template, String agentId) throws Exception;

    /**
     * Designs the artwork of a DRAFT kit product (a product pre-designed for the client's package
     * or plan) and returns its asset id, stored as a draft; null when the template is laid out from
     * the brand automatically and needs no design.
     */
    default String designDraft(String clientRef, PrintTemplate template) throws Exception {
        return null;
    }
}
