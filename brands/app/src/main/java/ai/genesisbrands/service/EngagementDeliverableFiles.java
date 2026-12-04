package ai.genesisbrands.service;

import ai.genesisbrands.agent.brandbook.BrandBookPrintReadyPreparer;
import ai.genesisbrands.fulfilment.library.DeliverableFiles;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Genesis Brands' {@link DeliverableFiles}: the stored brand book PDF of one direction of the
 * client's own engagement, so the brand kit can print it as a book. Same checks as the brand book
 * download: the engagement is the caller's, paid, and the direction is one the package owns.
 */
@Component
public class EngagementDeliverableFiles implements DeliverableFiles {

    private static final Logger log = LoggerFactory.getLogger(EngagementDeliverableFiles.class);

    private final EngagementRepository engagements;
    private final DirectionEntitlements entitlements;
    private final BlobStorageService blobs;
    private final ObjectMapper objectMapper;

    public EngagementDeliverableFiles(EngagementRepository engagements, DirectionEntitlements entitlements,
                                      BlobStorageService blobs, ObjectMapper objectMapper) {
        this.engagements = engagements;
        this.entitlements = entitlements;
        this.blobs = blobs;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<byte[]> pdf(String clientRef, String workItemId, String variantKey, String printKind) {
        if (clientRef == null || workItemId == null || variantKey == null
            || !BrandBookPrintReadyPreparer.KIND.equals(printKind)) return Optional.empty();
        Engagement e = engagements.findById(workItemId).orElse(null);
        if (e == null || !clientRef.equals(e.getClientUserId())) return Optional.empty();
        if (e.getPaymentStatus() != Engagement.PaymentStatus.PAID || !entitlements.owns(e, variantKey)) return Optional.empty();
        try {
            EngagementResults results = objectMapper.readValue(e.getResultsJson(), EngagementResults.class);
            DirectionOutput dir = results.directions() == null ? null : results.directions().stream()
                .filter(d -> d.direction().equalsIgnoreCase(variantKey)).findFirst().orElse(null);
            if (dir == null || dir.pdfBlobPath() == null) return Optional.empty();
            byte[] bytes = blobs.download(dir.pdfBlobPath());
            return bytes == null || bytes.length == 0 ? Optional.empty() : Optional.of(bytes);
        } catch (Exception ex) {
            log.warn("Could not read the brand book of engagement {} ({}): {}", workItemId, variantKey, ex.getMessage());
            return Optional.empty();
        }
    }
}
