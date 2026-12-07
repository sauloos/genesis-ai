package ai.genesisbrands.fulfilment.kits;

import ai.genesisbrands.fulfilment.StarterKitService;
import ai.genesisbrands.fulfilment.StarterKitTrigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * Core listener side of {@link StarterKitTrigger}. The tenant (stream K, brands/app) calls
 * {@code packageGranted} after payment; this applies every active kit that lists the package
 * code, off the calling thread, and never throws into the payment flow.
 */
@Component
public class StarterKitTriggerImpl implements StarterKitTrigger {

    private static final Logger log = LoggerFactory.getLogger(StarterKitTriggerImpl.class);

    private final StarterKitService kits;

    public StarterKitTriggerImpl(StarterKitService kits) {
        this.kits = kits;
    }

    @Override
    @Async
    public void packageGranted(String clientRef, String packageCode) {
        try {
            int n = kits.applyForPackage(clientRef, packageCode).size();
            log.info("Starter kits applied for package {}: {} item(s) created", packageCode, n);
        } catch (RuntimeException e) {
            log.warn("Starter kit trigger failed for package {}: {}", packageCode, e.getMessage());
        }
    }

    /** Applies one kit to a client in the background: idempotent, it makes only what is missing or failed. */
    @Override
    @Async
    public void applyKit(String clientRef, String kitId) {
        try {
            int n = kits.apply(clientRef, kitId).size();
            log.info("Starter kit {} re-applied: {} item(s) made", kitId, n);
        } catch (RuntimeException e) {
            log.warn("Starter kit {} re-apply failed: {}", kitId, e.getMessage());
        }
    }

    /** Makes one kit item again in the background; the earlier asset is archived when it succeeds. */
    @Override
    @Async
    public void remakeKitItem(String clientRef, String kitId, String itemId) {
        try {
            log.info("Kit item {} remade: {}", itemId, kits.remakeItem(clientRef, kitId, itemId).orElse("nothing made"));
        } catch (RuntimeException e) {
            log.warn("Kit item {} remake failed: {}", itemId, e.getMessage());
        }
    }
}
