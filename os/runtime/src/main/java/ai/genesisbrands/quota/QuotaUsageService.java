package ai.genesisbrands.quota;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;

/**
 * Tracks usage counts within rolling windows.
 * <p>
 * Windows:
 * <ul>
 *   <li><b>Weekly</b> ({@code WEEKLY}): ISO-week window, starts Monday 00:00 UTC.
 *       Used for Consultant rounds.</li>
 *   <li><b>Monthly</b> ({@code MONTHLY}): calendar month, starts the 1st at 00:00 UTC.
 *       Used for improvement runs and social assets.</li>
 * </ul>
 * Counter keys are opaque strings (e.g. {@code "consultant.round"}).
 * The service does not know what they mean — {@code AbilityEntitlements} interprets them.
 */
@Service
@RequiredArgsConstructor
public class QuotaUsageService {

    public static final String CONSULTANT_ROUND  = "consultant.round";
    public static final String IMPROVEMENT_RUN   = "improvement.run";
    public static final String SOCIAL_ASSET      = "social.asset";

    public enum WindowType { WEEKLY, MONTHLY }

    private final QuotaUsageRepository repo;

    // ── Incrementing ─────────────────────────────────────────────────────────

    @Transactional
    public void increment(String clientUserId, String counterKey, WindowType windowType) {
        repo.upsertIncrement(clientUserId, counterKey, windowStart(windowType), 1);
    }

    // ── Reading ──────────────────────────────────────────────────────────────

    /** Count for the CURRENT window. */
    public long countThisWindow(String clientUserId, String counterKey, WindowType windowType) {
        return repo.findByClientUserIdAndCounterKeyAndWindowStart(clientUserId, counterKey, windowStart(windowType))
                   .map(QuotaUsage::getCount)
                   .orElse(0L);
    }

    /**
     * Effective Consultant round allowance for the current week, including rollover.
     * Unused rounds from prior weeks bank up to {@code rolloverMaxWeeks * roundsPerWeek}.
     * <pre>
     *   banked = min(unused from prior N weeks, rolloverMaxWeeks * roundsPerWeek)
     *   effective = roundsPerWeek + banked
     * </pre>
     */
    public long effectiveConsultantRounds(String clientUserId, int roundsPerWeek, int rolloverMaxWeeks) {
        if (rolloverMaxWeeks <= 0) return roundsPerWeek;

        long usedThisWeek = countThisWindow(clientUserId, CONSULTANT_ROUND, WindowType.WEEKLY);

        // Sum used rounds in the previous N weeks
        Instant lookbackStart = weekStart(ZonedDateTime.now(ZoneOffset.UTC)
                .minusWeeks(rolloverMaxWeeks)).toInstant();
        long usedPrior = repo.sumSince(clientUserId, CONSULTANT_ROUND, lookbackStart)
                - usedThisWeek; // exclude current week

        long maxAllotted = (long) rolloverMaxWeeks * roundsPerWeek;
        long banked = Math.max(0, maxAllotted - usedPrior);
        banked = Math.min(banked, (long) rolloverMaxWeeks * roundsPerWeek); // cap

        return roundsPerWeek + banked;
    }

    /** Remaining Consultant rounds this week (with rollover). */
    public long remainingConsultantRounds(String clientUserId, int roundsPerWeek, int rolloverMaxWeeks) {
        long used = countThisWindow(clientUserId, CONSULTANT_ROUND, WindowType.WEEKLY);
        long effective = effectiveConsultantRounds(clientUserId, roundsPerWeek, rolloverMaxWeeks);
        return Math.max(0, effective - used);
    }

    /** Remaining improvement runs this calendar month. */
    public long remainingImprovementRuns(String clientUserId, int runsPerMonth) {
        long used = countThisWindow(clientUserId, IMPROVEMENT_RUN, WindowType.MONTHLY);
        return Math.max(0, runsPerMonth - used);
    }

    /** Remaining social asset generations this calendar month. */
    public long remainingAssets(String clientUserId, int assetsPerMonth) {
        long used = countThisWindow(clientUserId, SOCIAL_ASSET, WindowType.MONTHLY);
        return Math.max(0, assetsPerMonth - used);
    }

    // ── Window helpers ────────────────────────────────────────────────────────

    public static Instant windowStart(WindowType type) {
        ZonedDateTime now = ZonedDateTime.now(ZoneOffset.UTC);
        return switch (type) {
            case WEEKLY  -> weekStart(now).toInstant();
            case MONTHLY -> monthStart(now).toInstant();
        };
    }

    private static ZonedDateTime weekStart(ZonedDateTime dt) {
        return dt.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                 .truncatedTo(ChronoUnit.DAYS);
    }

    private static ZonedDateTime monthStart(ZonedDateTime dt) {
        return dt.with(TemporalAdjusters.firstDayOfMonth())
                 .truncatedTo(ChronoUnit.DAYS);
    }
}
