package ai.genesisbrands.fulfilment.library;

import java.util.Optional;

/**
 * Tenant SPI: the finished file of one of the client's own deliverables, for a deliverable the
 * tenant marks as printable ({@code ClientWorkItem.Asset.printKind}). The brand kit copies it into
 * a {@code ClientAsset} of that kind so it can go on a product that prints it as it is (a book).
 * <p>
 * The implementation must check that the work item belongs to {@code clientRef}; it is called
 * with the caller's own identity, never with anything the client supplied about ownership.
 */
public interface DeliverableFiles {

    /**
     * The PDF bytes of the deliverable, or empty when it is not this client's, not of that print
     * kind, or has no file yet.
     *
     * @param workItemId the deliverable's work item ({@code ClientWorkItem.id})
     * @param variantKey its variant ({@code ClientWorkItem.Variant.key})
     * @param printKind  the kind the tenant declared for it
     */
    Optional<byte[]> pdf(String clientRef, String workItemId, String variantKey, String printKind);
}
