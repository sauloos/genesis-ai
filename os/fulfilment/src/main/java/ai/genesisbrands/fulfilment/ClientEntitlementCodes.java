package ai.genesisbrands.fulfilment;

import java.util.List;

/**
 * Optional port: the package and subscription codes a client holds right now (e.g.
 * {@code package.basic}, {@code plan.pro}), read server-side. Core matches them against
 * {@link StarterKit} codes to grant print credit; it never learns what a code means. The tenant
 * implements it from its own grant records. Without a bean, no print credit is granted.
 */
public interface ClientEntitlementCodes {

    /** The client's active (unexpired) codes, newest first. */
    List<String> activeCodes(String clientRef);
}
