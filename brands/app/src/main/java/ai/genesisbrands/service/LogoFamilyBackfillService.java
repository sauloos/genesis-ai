package ai.genesisbrands.service;

import ai.genesisbrands.agent.logo.LogoExportService;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Gives the directions of already-delivered engagements the logo family. Deterministic and free:
 * it only calls {@link LogoExportService#export} (the layout renderer plus the ZIP). It never calls
 * a model and never touches the logo, Copy, Visual Identity, Playbook or Brand Book output.
 * A dry run (the default at the controller) lists what would be made and writes nothing.
 */
@Service
public class LogoFamilyBackfillService {

    private static final Logger log = LoggerFactory.getLogger(LogoFamilyBackfillService.class);

    private final EngagementRepository engagementRepo;
    private final LogoExportService logoExportService;
    private final ObjectMapper objectMapper;

    public LogoFamilyBackfillService(EngagementRepository engagementRepo, LogoExportService logoExportService,
                                     ObjectMapper objectMapper) {
        this.engagementRepo = engagementRepo;
        this.logoExportService = logoExportService;
        this.objectMapper = objectMapper;
    }

    public record Item(String engagementId, String clientUserId, String direction, String outcome, String detail) {}

    public record Report(boolean dryRun, int engagementsScanned, int wouldMake, int made, int failed, List<Item> items) {}

    /**
     * @param onlyEngagementId limit to one engagement, or null for every PAID + DONE client engagement
     * @param allDirections    every direction, instead of the chosen one only
     */
    public Report run(boolean dryRun, String onlyEngagementId, boolean allDirections) {
        List<Engagement> candidates = engagementRepo.findAllByStatusOrderByCreatedAtDesc(Engagement.Status.DONE).stream()
            .filter(e -> e.getSource() == Engagement.Source.CLIENT)
            .filter(e -> e.getPaymentStatus() == Engagement.PaymentStatus.PAID)
            .filter(e -> e.getClientUserId() != null && !e.getClientUserId().isBlank())
            .filter(e -> e.getResultsJson() != null && !e.getResultsJson().isBlank())
            .filter(e -> onlyEngagementId == null || onlyEngagementId.equals(e.getId()))
            .toList();
        List<Item> items = new ArrayList<>();
        int would = 0, made = 0, failed = 0;
        for (Engagement e : candidates) {
            List<DirectionOutput> directions;
            try {
                directions = objectMapper.readValue(e.getResultsJson(), EngagementResults.class).directions();
            } catch (Exception ex) {
                items.add(new Item(e.getId(), e.getClientUserId(), null, "unreadable", ex.getMessage()));
                failed++;
                continue;
            }
            if (directions == null) continue;
            for (DirectionOutput dir : directions) {
                if (dir == null || dir.direction() == null) continue;
                if (!allDirections && !isTarget(e, dir, directions)) continue;
                String skip = skipReason(dir);
                if (skip != null) {
                    items.add(new Item(e.getId(), e.getClientUserId(), dir.direction(), "skipped", skip));
                    continue;
                }
                would++;
                if (dryRun) {
                    items.add(new Item(e.getId(), e.getClientUserId(), dir.direction(), "would-make", null));
                    continue;
                }
                try {
                    if (makeFor(e.getId(), dir.direction())) {
                        made++;
                        items.add(new Item(e.getId(), e.getClientUserId(), dir.direction(), "made", null));
                    } else {
                        failed++;
                        items.add(new Item(e.getId(), e.getClientUserId(), dir.direction(), "failed", "no family rendered"));
                    }
                } catch (Exception ex) {
                    failed++;
                    log.warn("Logo family backfill failed for {} {}: {}", e.getId(), dir.direction(), ex.getMessage());
                    items.add(new Item(e.getId(), e.getClientUserId(), dir.direction(), "failed", ex.getMessage()));
                }
            }
        }
        log.info("Logo family backfill dryRun={} scanned={} wouldMake={} made={} failed={}",
            dryRun, candidates.size(), would, made, failed);
        return new Report(dryRun, candidates.size(), would, made, failed, items);
    }

    /** The chosen direction, or the only one when none is chosen. */
    static boolean isTarget(Engagement e, DirectionOutput dir, List<DirectionOutput> all) {
        String chosen = e.getChosenDirection();
        if (chosen != null && !chosen.isBlank()) return chosen.equalsIgnoreCase(dir.direction());
        return all.size() == 1;
    }

    /** Why a direction cannot get a family, or null when it can. */
    static String skipReason(DirectionOutput dir) {
        if (dir.logoFamily() != null && !dir.logoFamily().versions().isEmpty()) return "already has a family";
        if (dir.brief() == null || dir.visualIdentity() == null) return "no brief or visual identity";
        if (dir.logo() == null || !(dir.logo().isImage() || dir.logo().svgMarkup() != null)) return "no logo";
        return null;
    }

    /**
     * Renders one direction's family from a fresh read of the engagement, then replaces only that
     * direction's family and logo ZIP path (re-read again before the write so a concurrent client
     * change is not stomped; client-owned fields are re-synced from the row).
     */
    boolean makeFor(String engagementId, String direction) throws Exception {
        Engagement fresh = engagementRepo.findById(engagementId).orElseThrow();
        DirectionOutput dir = find(fresh, direction);
        if (dir == null || skipReason(dir) != null) return false;
        var visual = dir.visualIdentity();
        String primaryHex = visual.colorPalette() != null && !visual.colorPalette().isEmpty()
            ? visual.colorPalette().get(0).hex() : "#000000";
        LogoExportService.Package pkg = logoExportService.export(engagementId, dir.direction(), dir.logo(), primaryHex,
            LogoFamilyInputs.of(dir, LogoFamilyInputs.primaryFor(dir, false)), "family-" + UUID.randomUUID());
        if (pkg == null || pkg.family() == null || pkg.family().versions().isEmpty()) return false;

        Engagement current = engagementRepo.findById(engagementId).orElseThrow();
        EngagementResults results = objectMapper.readValue(current.getResultsJson(), EngagementResults.class);
        List<DirectionOutput> directions = new ArrayList<>(results.directions());
        boolean replaced = false;
        for (int i = 0; i < directions.size(); i++) {
            DirectionOutput d = directions.get(i);
            if (d.direction().equalsIgnoreCase(direction)) {
                String zip = pkg.zipBlobPath() != null ? pkg.zipBlobPath() : d.logoZipBlobPath();
                directions.set(i, new DirectionOutput(d.direction(), d.brief(), d.copy(), d.visualIdentity(), d.logo(),
                    d.playbook(), d.brandBook(), d.pdfBlobPath(), zip, pkg.family()));
                replaced = true;
            }
        }
        if (!replaced) return false;
        current.setResultsJson(objectMapper.writeValueAsString(new EngagementResults(directions)));
        current.setUpdatedAt(Instant.now());
        engagementRepo.save(current);
        return true;
    }

    private DirectionOutput find(Engagement e, String direction) throws Exception {
        return objectMapper.readValue(e.getResultsJson(), EngagementResults.class).directions().stream()
            .filter(d -> d.direction().equalsIgnoreCase(direction)).findFirst().orElse(null);
    }
}
