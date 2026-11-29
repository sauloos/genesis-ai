package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.SubscriptionTier;
import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.quota.QuotaClientEnricher;
import ai.genesisbrands.quota.QuotaProperties;
import ai.genesisbrands.quota.QuotaUsage;
import ai.genesisbrands.quota.QuotaUsageRepository;
import ai.genesisbrands.quota.QuotaUsageService;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.SubscriptionTierRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Admin REST endpoints for the quota enforcement dashboard.
 * Registered only via {@link ai.genesisbrands.config.QuotaAdminConfiguration} — never by
 * component scan.
 */
@RestController
@RequestMapping("/api/admin/quotas")
@RegisteredByConfiguration
@RequiredArgsConstructor
public class QuotaAdminController {

    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;
    private final QuotaProperties quotaProps;
    private final QuotaUsageRepository usageRepo;
    private final SubscriptionTierRepository tierRepo;
    private final ClientUserRepository clientUserRepo;
    private final ObjectProvider<QuotaClientEnricher> enricherProvider;

    // ── Status ────────────────────────────────────────────────────────────────

    /**
     * Returns the current enforcement state and the billing period label.
     * <pre>{ "enforce": false, "currentMonth": "2026-11", "currentWeek": "2026-W48" }</pre>
     */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status(HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();

        Instant monthWindowStart = QuotaUsageService.windowStart(QuotaUsageService.WindowType.MONTHLY);
        Instant weekWindowStart  = QuotaUsageService.windowStart(QuotaUsageService.WindowType.WEEKLY);

        YearMonth ym = YearMonth.from(monthWindowStart.atZone(ZoneOffset.UTC));
        String weekLabel = weekWindowStart.atZone(ZoneOffset.UTC)
                .format(DateTimeFormatter.ofPattern("YYYY-'W'ww"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enforce",      quotaProps.isEnforce());
        body.put("currentMonth", ym.toString());   // e.g. "2026-11"
        body.put("currentWeek",  weekLabel);        // e.g. "2026-W48"
        return ResponseEntity.ok(body);
    }

    // ── Config ────────────────────────────────────────────────────────────────

    /**
     * Returns the full tier definitions table (admin-editable in the DB).
     * <pre>[{ "tierKey": "starter", "roundsPerWeek": 25, "runsPerMonth": 3, "assetsPerMonth": 5, "rolloverMaxWeeks": 2 }, ...]</pre>
     */
    @GetMapping("/config")
    public ResponseEntity<List<Map<String, Object>>> config(HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();

        List<Map<String, Object>> tiers = tierRepo.findAll().stream()
                .sorted(Comparator.comparingInt(SubscriptionTier::getConsultantRoundsPerWeek))
                .map(t -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tierKey",          t.getTierKey());
                    m.put("roundsPerWeek",    t.getConsultantRoundsPerWeek());
                    m.put("runsPerMonth",     t.getImprovementRunsPerMonth());
                    m.put("assetsPerMonth",   t.getSocialAssetsPerMonth());
                    m.put("rolloverMaxWeeks", t.getRolloverMaxWeeks());
                    return m;
                })
                .toList();

        return ResponseEntity.ok(tiers);
    }

    // ── Usage ─────────────────────────────────────────────────────────────────

    /**
     * Returns per-client usage for the current billing windows. Rounds use the weekly
     * window; runs and assets use the monthly window. Limits are populated when a
     * {@link QuotaClientEnricher} bean is present (genesis-brands). Without it, limits
     * are returned as {@code -1} and tierKey / grantKey are null.
     */
    @GetMapping("/usage")
    public ResponseEntity<List<Map<String, Object>>> usage(HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();

        Instant weekStart  = QuotaUsageService.windowStart(QuotaUsageService.WindowType.WEEKLY);
        Instant monthStart = QuotaUsageService.windowStart(QuotaUsageService.WindowType.MONTHLY);

        // Collect usage rows by client
        Map<String, Long> roundsByClient = usageRepo
                .findAllByCounterKeyAndWindowStart(QuotaUsageService.CONSULTANT_ROUND, weekStart)
                .stream().collect(Collectors.toMap(QuotaUsage::getClientUserId, QuotaUsage::getCount));

        Map<String, Long> runsByClient = usageRepo
                .findAllByCounterKeyAndWindowStart(QuotaUsageService.IMPROVEMENT_RUN, monthStart)
                .stream().collect(Collectors.toMap(QuotaUsage::getClientUserId, QuotaUsage::getCount));

        Map<String, Long> assetsByClient = usageRepo
                .findAllByCounterKeyAndWindowStart(QuotaUsageService.SOCIAL_ASSET, monthStart)
                .stream().collect(Collectors.toMap(QuotaUsage::getClientUserId, QuotaUsage::getCount));

        // Union of all client IDs that have any usage this period
        Set<String> allClientIds = new HashSet<>();
        allClientIds.addAll(roundsByClient.keySet());
        allClientIds.addAll(runsByClient.keySet());
        allClientIds.addAll(assetsByClient.keySet());

        // Bulk-load client emails
        Map<String, String> emailByClientId = clientUserRepo.findAllById(allClientIds).stream()
                .collect(Collectors.toMap(ClientUser::getId, ClientUser::getEmail));

        // Optional enricher (available in genesis-brands, absent in genesis-os)
        QuotaClientEnricher enricher = enricherProvider.getIfAvailable();

        List<Map<String, Object>> rows = allClientIds.stream()
                .map(clientUserId -> {
                    long rounds = roundsByClient.getOrDefault(clientUserId, 0L);
                    long runs   = runsByClient.getOrDefault(clientUserId, 0L);
                    long assets = assetsByClient.getOrDefault(clientUserId, 0L);

                    QuotaClientEnricher.ClientTierInfo tierInfo =
                            enricher != null ? enricher.tierInfoFor(clientUserId).orElse(null) : null;

                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("clientUserId",  clientUserId);
                    row.put("clientEmail",   emailByClientId.getOrDefault(clientUserId, null));
                    row.put("grantKey",      tierInfo != null ? tierInfo.grantKey()      : null);
                    row.put("tierKey",       tierInfo != null ? tierInfo.tierKey()       : null);
                    row.put("rounds",        rounds);
                    row.put("roundsLimit",   tierInfo != null ? tierInfo.roundsPerWeek()  : -1);
                    row.put("runs",          runs);
                    row.put("runsLimit",     tierInfo != null ? tierInfo.runsPerMonth()   : -1);
                    row.put("assets",        assets);
                    row.put("assetsLimit",   tierInfo != null ? tierInfo.assetsPerMonth() : -1);
                    return row;
                })
                .sorted(Comparator.comparingDouble(QuotaAdminController::maxUsagePct).reversed())
                .toList();

        return ResponseEntity.ok(rows);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean isAdmin(HttpServletRequest req) {
        return adminAuth.isAdminRequest(req) || adminSession.hasValidSession(req);
    }

    /** Used to sort rows — returns the highest usage % across the three counters. -1 limit → treat as 0%. */
    private static double maxUsagePct(Map<String, Object> row) {
        return Math.max(
            pct((Number) row.get("rounds"), (Number) row.get("roundsLimit")),
            Math.max(
                pct((Number) row.get("runs"),   (Number) row.get("runsLimit")),
                pct((Number) row.get("assets"), (Number) row.get("assetsLimit"))
            )
        );
    }

    private static double pct(Number used, Number limit) {
        if (used == null || limit == null || limit.intValue() <= 0) return 0.0;
        return used.doubleValue() / limit.intValue();
    }
}
