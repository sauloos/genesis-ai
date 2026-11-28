package ai.genesisbrands.quota;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * Structural quota configuration — the parts that are ops/deployment concerns rather than
 * business-tunable values. Business quota values (rounds per week, runs per month, etc.) live
 * in the {@code subscription_tiers} table, editable from the admin UI without a redeploy.
 *
 * <pre>
 * genesis:
 *   quotas:
 *     enforce: false          # flip to true when usage counters are verified
 *     grace-days: 365         # Consultant-only access after package expires with no subscription
 *     grace-consultant-rounds-per-week: 5
 *     warning-threshold: 0.8  # show banner at 80% of weekly Consultant quota
 *     grant-tiers:            # maps grant key -> tier_key in subscription_tiers
 *       plan.starter: starter
 *       plan.growth: growth
 *       plan.pro: pro
 * </pre>
 */
@Component
@ConfigurationProperties(prefix = "genesis.quotas")
public class QuotaProperties {

    /** When false, all quota checks are bypassed. Set true only after usage counters are verified. */
    private boolean enforce = false;

    /** Days after a package grant (with no active subscription) before Consultant-only grace expires. */
    private int graceDays = 365;

    /** Consultant rounds per week in grace period (no subscription, package past honeymoon). */
    private int graceConsultantRoundsPerWeek = 5;

    /** Fraction of weekly Consultant quota at which to show a soft warning banner (0–1). */
    private double warningThreshold = 0.8;

    /**
     * Maps subscription plan grant keys to tier keys in the {@code subscription_tiers} table.
     * Example: {@code plan.growth -> growth}.
     * Package grant keys are NOT listed here — they resolve via
     * {@code ProductOption.honeymoonTierKey} during honeymoon, and fall through to grace after.
     */
    private Map<String, String> grantTiers = new HashMap<>(Map.of(
            "plan.starter", "starter",
            "plan.growth",  "growth",
            "plan.pro",     "pro"
    ));

    public boolean isEnforce() { return enforce; }
    public void setEnforce(boolean enforce) { this.enforce = enforce; }

    public int getGraceDays() { return graceDays; }
    public void setGraceDays(int graceDays) { this.graceDays = graceDays; }

    public int getGraceConsultantRoundsPerWeek() { return graceConsultantRoundsPerWeek; }
    public void setGraceConsultantRoundsPerWeek(int v) { this.graceConsultantRoundsPerWeek = v; }

    public double getWarningThreshold() { return warningThreshold; }
    public void setWarningThreshold(double warningThreshold) { this.warningThreshold = warningThreshold; }

    public Map<String, String> getGrantTiers() { return grantTiers; }
    public void setGrantTiers(Map<String, String> grantTiers) { this.grantTiers = grantTiers; }
}
