package ai.genesisbrands.service;

import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.repository.AgentRegenerationJobRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Puts a client's regeneration drafts (jobs waiting in AWAITING_APPROVAL) in the shared
 * decisions list, so a draft stays findable after the dialog that created it is closed.
 * Approve and reject go through {@link AgentRegenerationService}, so the archive-then-swap
 * and the cascade stay exactly as they are for the dialog.
 */
@Component
public class RegenerationDecisionProvider implements ClientDecisionProvider {

    static final String PREFIX = "regen:";

    private final AgentRegenerationJobRepository jobRepo;
    private final EngagementRepository engagementRepo;
    private final AgentRegenerationService regenerationService;
    private final AgentCatalogService catalog;
    private final List<CoreAgent> agents;
    private final ObjectMapper objectMapper;

    public RegenerationDecisionProvider(AgentRegenerationJobRepository jobRepo, EngagementRepository engagementRepo,
                                        AgentRegenerationService regenerationService, AgentCatalogService catalog,
                                        List<CoreAgent> agents, ObjectMapper objectMapper) {
        this.jobRepo = jobRepo;
        this.engagementRepo = engagementRepo;
        this.regenerationService = regenerationService;
        this.catalog = catalog;
        this.agents = agents;
        this.objectMapper = objectMapper;
    }

    @Override
    public String kind() {
        return "regen";
    }

    @Override
    public List<ClientDecision> pending(String clientUserId) {
        return visibleJobs(clientUserId).stream().map(this::toDecision).toList();
    }

    @Override
    public int pendingCount(String clientUserId) {
        return visibleJobs(clientUserId).size();
    }

    @Override
    public void decide(String clientUserId, String decisionId, DecisionVerdict verdict, String feedback) {
        if (decisionId == null || !decisionId.startsWith(PREFIX)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Decision not found");
        }
        String jobId = decisionId.substring(PREFIX.length());
        AgentRegenerationJob job = jobRepo.findById(jobId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Decision not found"));
        // Approving applies an agent's result to the client's brand, so the same customer gate applies.
        catalog.requireAvailableForLiveView(job.getAgentId());
        // The service checks ownership too; a draft that is not this client's reads as not found.
        Engagement engagement = engagementRepo.findById(job.getEngagementId()).orElse(null);
        if (engagement == null || !clientUserId.equals(engagement.getClientUserId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Decision not found");
        }
        if (verdict == DecisionVerdict.APPROVE) regenerationService.approve(jobId, clientUserId);
        else regenerationService.reject(jobId, clientUserId, feedback);
    }

    private List<AgentRegenerationJob> visibleJobs(String clientUserId) {
        List<String> engagementIds = engagementRepo.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId)
            .stream().map(Engagement::getId).toList();
        if (engagementIds.isEmpty()) return List.of();
        return jobRepo.findByEngagementIdInAndStatusOrderByCompletedAtDesc(
                engagementIds, AgentRegenerationJob.Status.AWAITING_APPROVAL)
            .stream().filter(j -> catalog.isAvailableForLiveView(j.getAgentId())).toList();
    }

    private ClientDecision toDecision(AgentRegenerationJob job) {
        String agentName = agents.stream().filter(a -> a.agentId().equals(job.getAgentId()))
            .map(CoreAgent::displayName).findFirst().orElse(job.getAgentId());
        String direction = job.getDirection() == null ? "" : job.getDirection().toLowerCase();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("jobId", job.getId());
        payload.put("engagementId", job.getEngagementId());
        payload.put("direction", job.getDirection());
        return new ClientDecision(
            PREFIX + job.getId(), kind(),
            "New " + agentName.toLowerCase() + " draft",
            "A new version for your " + direction + " direction is ready. Nothing changes until you approve it.",
            job.getCompletedAt() != null ? job.getCompletedAt() : job.getCreatedAt(),
            job.getAgentId(), agentName, preview(job),
            new ClientDecision.Actions("Use this version", "Keep the current one"),
            null, payload);
    }

    private ClientDecision.Preview preview(AgentRegenerationJob job) {
        DirectionOutput draft = null;
        try {
            if (job.getDraftOutputJson() != null) draft = objectMapper.readValue(job.getDraftOutputJson(), DirectionOutput.class);
        } catch (Exception ignored) {
            // A draft that does not parse still shows the generic line below.
        }
        if (draft == null) return ClientDecision.Preview.text("The draft is ready to review.");
        switch (job.getAgentId()) {
            case "logo":
                if (draft.logo() != null && draft.logo().imageUrl() != null) {
                    return ClientDecision.Preview.image(draft.logo().imageUrl());
                }
                break;
            case "copy":
                if (draft.copy() != null) {
                    String text = joinLines(draft.copy().tagline(), draft.copy().missionStatement());
                    if (!text.isBlank()) return ClientDecision.Preview.text(text);
                }
                break;
            case "visual-identity":
                if (draft.visualIdentity() != null) {
                    var vi = draft.visualIdentity();
                    String colours = vi.colorPalette() == null ? "" : vi.colorPalette().stream()
                        .map(c -> c.name() + " " + c.hex()).collect(Collectors.joining(", "));
                    String fonts = vi.typography() == null ? "" : vi.typography().headlineFont() + " and " + vi.typography().bodyFont();
                    String text = joinLines(colours.isBlank() ? null : "Colours: " + colours,
                        fonts.isBlank() ? null : "Fonts: " + fonts);
                    if (!text.isBlank()) return ClientDecision.Preview.text(text);
                }
                break;
            default:
                break;
        }
        return ClientDecision.Preview.text("The new " + job.getAgentId().replace('-', ' ') + " is ready to review.");
    }

    private static String joinLines(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isBlank()) continue;
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(p.trim());
        }
        return sb.toString();
    }
}
