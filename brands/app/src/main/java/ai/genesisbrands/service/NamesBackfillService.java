package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyAgent;
import ai.genesisbrands.agent.copy.CopyOutput;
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

/**
 * Gives delivered brands made before names existed a suggested descriptor: one short Copy agent
 * call per direction ({@link CopyAgent#suggestNames}), stored as chosenBy "suggested" so the
 * client sees it as our pick and confirms or changes it in the brandName widget. The brand book
 * and logo files are left as they are until the client chooses. A dry run writes nothing and
 * calls no model.
 */
@Service
public class NamesBackfillService {

    private static final Logger log = LoggerFactory.getLogger(NamesBackfillService.class);

    private final EngagementRepository engagementRepo;
    private final CopyAgent copyAgent;
    private final ObjectMapper objectMapper;

    public NamesBackfillService(EngagementRepository engagementRepo, CopyAgent copyAgent, ObjectMapper objectMapper) {
        this.engagementRepo = engagementRepo;
        this.copyAgent = copyAgent;
        this.objectMapper = objectMapper;
    }

    public record Item(String engagementId, String direction, String outcome, String detail) {}

    public record Report(boolean dryRun, int engagementsScanned, int wouldMake, int made, int failed, List<Item> items) {}

    public Report run(boolean dryRun, String onlyEngagementId) {
        List<Engagement> candidates = engagementRepo.findAllByStatusOrderByCreatedAtDesc(Engagement.Status.DONE).stream()
            .filter(e -> e.getSource() == Engagement.Source.CLIENT)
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
                items.add(new Item(e.getId(), null, "unreadable", ex.getMessage()));
                failed++;
                continue;
            }
            if (directions == null) continue;
            for (DirectionOutput dir : directions) {
                if (dir == null || dir.direction() == null || !LogoFamilyBackfillService.isTarget(e, dir, directions)) continue;
                String skip = skipReason(dir);
                if (skip != null) {
                    items.add(new Item(e.getId(), dir.direction(), "skipped", skip));
                    continue;
                }
                would++;
                if (dryRun) {
                    items.add(new Item(e.getId(), dir.direction(), "would-make", dir.brief().brand().name()));
                    continue;
                }
                try {
                    String made1 = makeFor(e.getId(), dir.direction());
                    if (made1 != null) {
                        made++;
                        items.add(new Item(e.getId(), dir.direction(), "made", made1));
                    } else {
                        failed++;
                        items.add(new Item(e.getId(), dir.direction(), "failed", "no usable descriptor"));
                    }
                } catch (Exception ex) {
                    failed++;
                    log.warn("Names backfill failed for {} {}: {}", e.getId(), dir.direction(), ex.getMessage());
                    items.add(new Item(e.getId(), dir.direction(), "failed", ex.getMessage()));
                }
            }
        }
        log.info("Names backfill dryRun={} scanned={} wouldMake={} made={} failed={}", dryRun, candidates.size(), would, made, failed);
        return new Report(dryRun, candidates.size(), would, made, failed, items);
    }

    static String skipReason(DirectionOutput dir) {
        if (dir.copy() == null) return "no copy";
        if (dir.copy().names() != null && dir.copy().names().descriptor() != null) return "already has names";
        if (dir.brief() == null || dir.brief().brand() == null) return "no brief";
        return null;
    }

    /** Suggests names, then writes only that direction's copy names onto a fresh read; returns the descriptor. */
    String makeFor(String engagementId, String direction) throws Exception {
        Engagement fresh = engagementRepo.findById(engagementId).orElseThrow();
        DirectionOutput dir = find(fresh, direction);
        if (dir == null || skipReason(dir) != null) return null;
        CopyOutput.NameSystem names = copyAgent.suggestNames(dir.brief(), dir.copy());
        if (names == null || names.descriptor() == null) return null;
        if (fresh.getLegalName() != null && !fresh.getLegalName().isBlank()) names = names.withLegalName(fresh.getLegalName().strip());

        Engagement current = engagementRepo.findById(engagementId).orElseThrow();
        EngagementResults results = objectMapper.readValue(current.getResultsJson(), EngagementResults.class);
        List<DirectionOutput> directions = new ArrayList<>(results.directions());
        boolean replaced = false;
        for (int i = 0; i < directions.size(); i++) {
            DirectionOutput d = directions.get(i);
            if (d.direction().equalsIgnoreCase(direction) && d.copy() != null && skipReason(d) == null) {
                directions.set(i, new DirectionOutput(d.direction(), d.brief(), d.copy().withNames(names), d.visualIdentity(),
                    d.logo(), d.playbook(), d.brandBook(), d.pdfBlobPath(), d.logoZipBlobPath(), d.logoFamily()));
                replaced = true;
            }
        }
        if (!replaced) return null;
        current.setResultsJson(objectMapper.writeValueAsString(new EngagementResults(directions)));
        current.setUpdatedAt(Instant.now());
        engagementRepo.save(current);
        return names.descriptor();
    }

    private DirectionOutput find(Engagement e, String direction) throws Exception {
        return objectMapper.readValue(e.getResultsJson(), EngagementResults.class).directions().stream()
            .filter(d -> d.direction().equalsIgnoreCase(direction)).findFirst().orElse(null);
    }
}
