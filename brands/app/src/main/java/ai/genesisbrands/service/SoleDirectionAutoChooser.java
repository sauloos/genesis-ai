package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * LEGACY behaviour. Every new run makes and delivers three directions and the client always chooses, so
 * a new run never reaches this (it needs exactly one delivered direction). It stays so older engagements
 * that delivered a single direction keep working: there is nothing to choose between, so it is chosen
 * for the client. Applied lazily wherever the choice is read. Never overrides a choice already made.
 */
@Component
public class SoleDirectionAutoChooser {

    private final EngagementRepository engagementRepo;
    private final ObjectMapper objectMapper;

    public SoleDirectionAutoChooser(EngagementRepository engagementRepo, ObjectMapper objectMapper) {
        this.engagementRepo = engagementRepo;
        this.objectMapper = objectMapper;
    }

    /** Chooses the sole delivered direction when none is chosen; returns the (possibly saved) engagement. */
    public Engagement apply(Engagement e) {
        if (e == null || e.getStatus() != Engagement.Status.DONE) return e;
        if (e.getChosenDirection() != null && !e.getChosenDirection().isBlank()) return e;
        String sole = soleDelivered(parse(e.getResultsJson()));
        if (sole == null) return e;
        // updatedAt stays: nothing about the work changed, and it dates the delivery on the dashboard.
        e.setChosenDirection(sole.toUpperCase());
        return engagementRepo.save(e);
    }

    /** The one direction with a deliverable (brand book or logo), or null when there are none or several. */
    static String soleDelivered(EngagementResults results) {
        if (results == null || results.directions() == null) return null;
        List<DirectionOutput> delivered = results.directions().stream()
            .filter(d -> d != null && d.direction() != null && (d.pdfBlobPath() != null || d.logo() != null))
            .toList();
        return delivered.size() == 1 ? delivered.get(0).direction() : null;
    }

    private EngagementResults parse(String json) {
        if (json == null) return null;
        try {
            return objectMapper.readValue(json, EngagementResults.class);
        } catch (Exception ex) {
            return null;
        }
    }
}
