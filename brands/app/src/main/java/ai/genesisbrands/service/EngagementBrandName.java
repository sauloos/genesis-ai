package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyOutput;
import ai.genesisbrands.agent.core.BrandNames;
import ai.genesisbrands.controller.BrandNameSource;
import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The brandName widget's view of the client's active brand: its chosen direction's name forms
 * (the Copy agent's name system) and the legal name from account settings. Choosing a descriptor
 * runs as a regeneration job with no model call (AgentRegenerationService.applyDescriptor).
 */
@Component
@RequiredArgsConstructor
public class EngagementBrandName implements BrandNameSource {

    private final ClientBrands clientBrands;
    private final DirectionEntitlements entitlements;
    private final AgentRegenerationService regenerationService;
    private final ObjectMapper objectMapper;

    /** The engagement and direction a client's names belong to. */
    record Target(Engagement engagement, DirectionOutput direction) {}

    @Override
    public Optional<Names> namesFor(String clientUserId) {
        return target(clientUserId).map(t -> namesOf(t.direction(), t.engagement().getLegalName()));
    }

    @Override
    public String chooseDescriptor(String clientUserId, String descriptor) {
        Target t = target(clientUserId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No finished brand yet"));
        entitlements.requireOwns(t.engagement(), t.direction().direction());
        AgentRegenerationJob job = regenerationService.queueDescriptor(
            t.engagement().getId(), t.direction().direction(), descriptor);
        regenerationService.applyDescriptor(job.getId());
        return job.getId();
    }

    /** The active brand's newest finished engagement, and its chosen direction (or its only one). */
    Optional<Target> target(String clientUserId) {
        for (Engagement e : clientBrands.activeEngagements(clientUserId)) {
            if (e.getStatus() != Engagement.Status.DONE || e.getResultsJson() == null) continue;
            List<DirectionOutput> dirs;
            try {
                dirs = objectMapper.readValue(e.getResultsJson(), EngagementResults.class).directions();
            } catch (Exception ex) {
                continue;
            }
            if (dirs == null || dirs.isEmpty()) continue;
            String chosen = e.getChosenDirection();
            DirectionOutput pick = null;
            if (chosen != null && !chosen.isBlank()) {
                pick = dirs.stream().filter(d -> d != null && chosen.equalsIgnoreCase(d.direction())).findFirst().orElse(null);
            } else if (dirs.size() == 1) {
                pick = dirs.get(0);
            }
            if (pick != null && pick.copy() != null && entitlements.owns(e, pick.direction())) {
                return Optional.of(new Target(e, pick));
            }
        }
        return Optional.empty();
    }

    static Names namesOf(DirectionOutput dir, String legalName) {
        String brandName = dir.brief() != null && dir.brief().brand() != null
            ? BrandNames.tradingName(dir.brief().brand().name()) : null;
        CopyOutput.NameSystem names = dir.copy().names();
        List<Option> options = new ArrayList<>();
        String descriptor = null;
        String chosenBy = null;
        if (names != null) {
            descriptor = names.descriptor();
            chosenBy = names.chosen() != null ? names.chosenBy() : names.recommended() != null ? "recommended" : null;
            if (names.descriptors() != null) {
                for (CopyOutput.Descriptor d : names.descriptors()) {
                    if (d == null || d.text() == null || d.text().isBlank()) continue;
                    options.add(new Option(d.text(), d.reason(), d.text().equalsIgnoreCase(names.recommended())));
                }
            }
        }
        String legal = legalName != null && !legalName.isBlank() ? legalName.strip()
            : names != null ? names.legalName() : null;
        return new Names(brandName, descriptor, chosenBy, List.copyOf(options), legal,
            BrandNames.descriptorUnder(brandName, descriptor),
            descriptor == null ? null : BrandNames.fullName(brandName, descriptor, names.fullName()),
            BrandNames.nameOver(brandName, descriptor));
    }
}
