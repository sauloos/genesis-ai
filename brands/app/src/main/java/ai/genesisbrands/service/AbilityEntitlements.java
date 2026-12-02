package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.SubscriptionTier;
import ai.genesisbrands.quota.QuotaProperties;
import ai.genesisbrands.quota.QuotaUsageService;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.ProductOptionRepository;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

/**
 * Resolves a client's effective ability tier and enforces windowed quotas.
 *
 * <h3>Tier resolution (in priority order):</h3>
 * <ol>
 *   <li>Active subscription grant ({@code plan.*}) → mapped via {@code genesis.quotas.grant-tiers}.</li>
 *   <li>Package grant ({@code package.*}) whose age &lt; {@code ProductOption.honeymoonDays}
 *       → the option's {@code honeymoonTierKey}.</li>
 *   <li>Package grant past honeymoon, no subscription → grace pseudo-tier (config-defined).</li>
 *   <li>No grants → no abilities.</li>
 * </ol>
 *
 * Inert (all quotas pass) unless {@code genesis.quotas.enforce=true}.
 */
@Service
public class AbilityEntitlements {

    private final ClientGrantRepository grants;
    private final SubscriptionTierRepository tiers;
    private final ProductOptionRepository options;
    private final QuotaUsageService usage;
    private final QuotaProperties props;
    private final boolean enforce;

    public AbilityEntitlements(ClientGrantRepository grants,
                                SubscriptionTierRepository tiers,
                                ProductOptionRepository options,
                                QuotaUsageService usage,
                                QuotaProperties props,
                                @Value("${genesis.quotas.enforce:false}") boolean enforce) {
        this.grants  = grants;
        this.tiers   = tiers;
        this.options = options;
        this.usage   = usage;
        this.props   = props;
        this.enforce = enforce;
    }

    // ── Tier resolution ───────────────────────────────────────────────────────

    /**
     * Returns the effective {@link SubscriptionTier} for the client right now,
     * or empty if they have no abilities at all.
     */
    public Optional<SubscriptionTier> effectiveTier(String clientUserId) {
        List<ClientGrant> clientGrants =
                grants.findAllByClientUserIdOrderByGrantedAtDesc(clientUserId);

        Instant now = Instant.now();

        // 1. Active (non-expired) subscription grant
        Optional<SubscriptionTier> plan = Optional.empty();
        for (ClientGrant g : clientGrants) {
            if (g.getGrantKey() == null || !g.getGrantKey().startsWith("plan.")) continue;
            if (g.getExpiresAt() != null && !g.getExpiresAt().isAfter(now)) continue; // lapsed
            String tierKey = props.getGrantTiers().get(g.getGrantKey());
            if (tierKey != null) {
                plan = tiers.findById(tierKey);
                if (plan.isPresent()) break;
            }
        }

        // 2. Newest package grant — its honeymoon tier while it lasts. During the honeymoon the
        //    client gets the better of the honeymoon tier and their plan (a Starter plan bought with
        //    Professional must not cut the 30 days of Pro short); afterwards the plan alone counts.
        for (ClientGrant g : clientGrants) {
            if (g.getGrantKey() != null && g.getGrantKey().startsWith("package.")) {
                long daysOld = ChronoUnit.DAYS.between(g.getGrantedAt(), now);
                Optional<SubscriptionTier> honeymoon = options.findByGrantKey(g.getGrantKey())
                        .stream()
                        .filter(o -> o.getHoneymoonTierKey() != null)
                        .filter(o -> daysOld < o.getHoneymoonDays())
                        .findFirst()
                        .flatMap(o -> tiers.findById(o.getHoneymoonTierKey()));
                if (honeymoon.isPresent()) {
                    return plan.isPresent() && !isBetter(honeymoon.get(), plan.get()) ? plan : honeymoon;
                }
                if (plan.isPresent()) return plan;

                // 3. Past honeymoon — grace tier if still within grace period
                if (daysOld < props.getGraceDays()) {
                    // Return a synthetic grace tier (not persisted)
                    return Optional.of(graceTier());
                }
                break; // only the newest package counts
            }
        }
        if (plan.isPresent()) return plan;

        // 4. No grants or all expired
        return Optional.empty();
    }

    /** Whether {@code a} gives more than {@code b}: Consultant rounds first, then runs, then assets. */
    static boolean isBetter(SubscriptionTier a, SubscriptionTier b) {
        int c = Integer.compare(a.getConsultantRoundsPerWeek(), b.getConsultantRoundsPerWeek());
        if (c == 0) c = Integer.compare(a.getImprovementRunsPerMonth(), b.getImprovementRunsPerMonth());
        if (c == 0) c = Integer.compare(a.getSocialAssetsPerMonth(), b.getSocialAssetsPerMonth());
        return c > 0;
    }

    // ── Quota status ──────────────────────────────────────────────────────────

    /** Whether quotas are enforced at all ({@code genesis.quotas.enforce}); off means nothing is counted against the client. */
    public boolean isEnforced() {
        return enforce;
    }

    public QuotaStatus quotaStatus(String clientUserId) {
        Optional<SubscriptionTier> tier = effectiveTier(clientUserId);
        if (tier.isEmpty()) {
            return new QuotaStatus(null, 0, 0, 0, 0, 0, 0, false);
        }
        SubscriptionTier t = tier.get();
        long rounds    = usage.remainingConsultantRounds(clientUserId, t.getConsultantRoundsPerWeek(), t.getRolloverMaxWeeks());
        long runs      = usage.remainingImprovementRuns(clientUserId, t.getImprovementRunsPerMonth());
        long assets    = usage.remainingAssets(clientUserId, t.getSocialAssetsPerMonth());
        boolean warn   = rounds <= (long) Math.floor(t.getConsultantRoundsPerWeek() * (1 - props.getWarningThreshold()));
        return new QuotaStatus(t.getTierKey(),
                rounds, t.getConsultantRoundsPerWeek(),
                runs, t.getImprovementRunsPerMonth(),
                assets, t.getSocialAssetsPerMonth(), warn);
    }

    // ── Enforcement ───────────────────────────────────────────────────────────

    /**
     * Throws 429 if the client has exhausted their weekly Consultant rounds.
     * No-op when enforce=false.
     */
    public void requireConsultantRound(String clientUserId) {
        if (!enforce) return;
        Optional<SubscriptionTier> tier = effectiveTier(clientUserId);
        if (tier.isEmpty()) throw quota("No active plan — subscribe to continue using the Consultant.");
        SubscriptionTier t = tier.get();
        long remaining = usage.remainingConsultantRounds(clientUserId,
                t.getConsultantRoundsPerWeek(), t.getRolloverMaxWeeks());
        if (remaining <= 0) throw quota("Weekly Consultant limit reached — resets Monday.");
    }

    /**
     * Throws 429 if the client has exhausted their monthly improvement runs.
     * No-op when enforce=false.
     */
    public void requireImprovementRun(String clientUserId) {
        if (!enforce) return;
        Optional<SubscriptionTier> tier = effectiveTier(clientUserId);
        if (tier.isEmpty()) throw quota("No active plan — subscribe to run improvements.");
        SubscriptionTier t = tier.get();
        long remaining = usage.remainingImprovementRuns(clientUserId, t.getImprovementRunsPerMonth());
        if (remaining <= 0) throw quota("Monthly improvement limit reached — resets next month.");
    }

    /**
     * Throws 429 if the client has exhausted their monthly social asset generations.
     * No-op when enforce=false.
     */
    public void requireAsset(String clientUserId) {
        if (!enforce) return;
        Optional<SubscriptionTier> tier = effectiveTier(clientUserId);
        if (tier.isEmpty()) throw quota("No active plan — subscribe to generate assets.");
        SubscriptionTier t = tier.get();
        long remaining = usage.remainingAssets(clientUserId, t.getSocialAssetsPerMonth());
        if (remaining <= 0) throw quota("Monthly asset limit reached — resets next month.");
    }

    // ── Internal helpers ──────────────────────────────────────────────────────

    private SubscriptionTier graceTier() {
        SubscriptionTier grace = new SubscriptionTier();
        grace.setTierKey("grace");
        grace.setConsultantRoundsPerWeek(props.getGraceConsultantRoundsPerWeek());
        grace.setImprovementRunsPerMonth(0);
        grace.setSocialAssetsPerMonth(0);
        grace.setRolloverMaxWeeks(0);
        return grace;
    }

    private static ResponseStatusException quota(String msg) {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, msg);
    }

    /** DTO returned by {@link #quotaStatus(String)}. */
    public record QuotaStatus(
            String tierKey,
            long consultantRoundsRemaining, int consultantRoundsPerWeek,
            long improvementRunsRemaining, int improvementRunsPerMonth,
            long assetsRemaining, int assetsPerMonth,
            boolean consultantWarning) {}
}
