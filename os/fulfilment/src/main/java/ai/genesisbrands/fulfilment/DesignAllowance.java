package ai.genesisbrands.fulfilment;

import java.util.Optional;

/**
 * Optional port: how many new designs a client may still start this month, and the act of using
 * one. The brand kit's "Design it" (a product that has no design yet) goes through it, so a
 * tenant can count it against its own monthly asset quota. Without a bean designs are unlimited.
 */
public interface DesignAllowance {

    /**
     * @param remaining designs left this month
     * @param perMonth  the monthly allowance
     * @param enforced  false when the tenant counts but does not block
     */
    record Allowance(long remaining, int perMonth, boolean enforced) {}

    /** The client's allowance, or empty when designs are not limited. */
    Optional<Allowance> allowance(String clientRef);

    /**
     * Uses one design.
     *
     * @throws IllegalStateException with a client-facing message when none are left
     */
    void consume(String clientRef);
}
