package ai.genesisbrands.service;

import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Genesis Brands' {@link ConsultantToolProvider}: lets the customer-facing Consultant chat
 * trigger regeneration of its own client's SLOT agent output, through the exact same
 * draft/approve/reject gate as the Live Dashboard ({@link AgentRegenerationService}) — never
 * an immediate mutation. Only ever attached to a chat when the admin has turned Consultant's
 * {@code toolsEnabled} flag on and the request's Source is CUSTOMER (see
 * {@code ConsultantService.buildToolOptions} in brain-engine-core) — the admin/Playground
 * "pure consultant" sandbox never gets these tools regardless of the toggle.
 * <p>
 * {@code subjectId} here is always {@code "engagement:" + engagementId}, the synthetic id
 * {@link BrandConsultantSubjectProvider} resolves and {@code ClientConsultantController} is
 * the only ever caller to construct — so the engagement it names is already known to belong
 * to the authenticated client by the time a tool executes.
 * <p>
 * A regeneration spends one of the client's improvement runs, so when the core
 * {@link ConsultantActions} is present the tools only propose it: the chat shows a confirm card
 * with the cost, and {@link RegenerationActionHandler} starts the job when the client presses
 * Confirm. Without it (a deployment with no action store) the tools start the job directly.
 */
@Component
public class ConsultantRegenerationToolProvider implements ConsultantToolProvider {

    private static final String ENGAGEMENT_PREFIX = "engagement:";

    private final DirectionEntitlements entitlements;

    private record ToolSpec(String agentId, String toolName, String description) {}

    private static final String DIRECTION_NOTE = " Works on the client's chosen direction unless you pass"
        + " `direction` (the key of another direction in their package, e.g. ANCHORED); only directions the client owns"
        + " are accepted.";

    private static final List<ToolSpec> TOOL_SPECS = List.of(
        new ToolSpec("copy", "regenerate_copy",
            "Regenerate this client's tagline, mission statement, brand story, elevator pitch and tone guide. Produces a draft the client must review and approve from their Inbox before anything changes."),
        new ToolSpec("visual-identity", "regenerate_visual_identity",
            "Regenerate this client's colour palette and typography. Produces a draft the client must review and approve from their Inbox before anything changes."),
        new ToolSpec("logo", "regenerate_logo",
            "Regenerate this client's logo concept. Produces a draft the client must review and approve from their Inbox before anything changes."),
        new ToolSpec("playbook", "regenerate_playbook",
            "Regenerate this client's brand playbook. Produces a draft the client must review and approve from their Inbox before anything changes."),
        new ToolSpec("brand-book", "regenerate_brand_book",
            "Regenerate this client's brand book. Produces a draft the client must review and approve from their Inbox before anything changes.")
    );

    private final AgentRegenerationService regenerationService;
    private final EngagementRepository engagementRepo;
    private final AgentCatalogService catalogService;
    private final ObjectProvider<ConsultantActions> actions;
    private final AbilityEntitlements abilities;

    public ConsultantRegenerationToolProvider(AgentRegenerationService regenerationService,
                                               EngagementRepository engagementRepo,
                                               AgentCatalogService catalogService,
                                               DirectionEntitlements entitlements,
                                               ObjectProvider<ConsultantActions> actions,
                                               AbilityEntitlements abilities) {
        this.actions = actions;
        this.abilities = abilities;
        this.entitlements = entitlements;
        this.regenerationService = regenerationService;
        this.engagementRepo = engagementRepo;
        this.catalogService = catalogService;
    }

    @Override
    public List<ToolCallback> toolsFor(String subjectId) {
        if (subjectId == null || !subjectId.startsWith(ENGAGEMENT_PREFIX)) {
            return List.of();
        }
        String engagementId = subjectId.substring(ENGAGEMENT_PREFIX.length());

        // Only offer tools for agents a customer may reach through Consultant tools (live view
        // OR availableForConsultant) — a customer chat must not reach an agent the admin hasn't
        // opened to customers.
        return TOOL_SPECS.stream()
            .filter(spec -> catalogService.isAvailableForCustomerTools(spec.agentId()))
            .<ToolCallback>map(spec -> FunctionToolCallback
                .builder(spec.toolName(), (RegenerateInput input) -> regenerate(engagementId, spec, input))
                .description(spec.description() + DIRECTION_NOTE)
                .inputType(RegenerateInput.class)
                .build())
            .toList();
    }

    private String regenerate(String engagementId, ToolSpec spec, RegenerateInput input) {
        String agentId = spec.agentId();
        Engagement engagement = engagementRepo.findById(engagementId)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + engagementId));
        String feedback = input != null ? input.feedback() : null;
        String asked = input != null && input.direction() != null && !input.direction().isBlank()
            ? input.direction().trim().toUpperCase() : null;
        String direction = asked != null ? asked : engagement.getChosenDirection();
        if (direction == null || direction.isBlank()) {
            return "The client has not chosen a direction yet. Ask which direction they mean, then pass it as `direction`.";
        }
        // Customer tools never act on a direction outside the client's package (same rule as downloads).
        if (!entitlements.owns(engagement, direction)) {
            return "The " + direction + " direction is not in this client's package, so it cannot be changed. "
                + "They can unlock it from their brand kit.";
        }

        ConsultantActions store = actions == null ? null : actions.getIfAvailable();
        String clientUserId = engagement.getClientUserId();
        if (store != null && clientUserId != null) {
            String[] cost = RegenerationActionHandler.cost(abilities, clientUserId);
            String thing = RegenerationActionHandler.thing(agentId);
            String detail = "A new draft of your " + thing + " for the " + label(direction) + " direction"
                + (feedback != null && !feedback.isBlank() ? ", following: \u201c" + feedback.trim() + "\u201d" : "")
                + ". Nothing changes until you approve the draft.";
            Map<String, String> params = new java.util.TreeMap<>();
            params.put("engagementId", engagementId);
            params.put("direction", direction);
            params.put("agentId", agentId);
            if (feedback != null && !feedback.isBlank()) params.put("feedback", feedback.trim());
            store.propose(clientUserId, new ConsultantActions.Proposal(RegenerationActionHandler.TYPE,
                "Regenerate your " + thing + "?", detail, cost[0], cost[1],
                cost[1] != null ? "/live/subscribe" : null, cost[1] != null ? "See plans" : null, params));
            return cost[1] != null
                ? "Proposed, but the client cannot run it right now: " + cost[1] + " A card in the chat says so and links to their plans. Do not retry."
                : "A confirmation card is now shown under your reply with the cost (" + cost[0] + "). Nothing has started: "
                    + "tell the client in one short sentence to press Confirm on the card if they want it. Do not call this tool again for the same request.";
        }

        AgentRegenerationJob job = regenerationService.requestRegeneration(
            engagementId, direction, agentId, feedback, engagement.getClientUserId(),
            AgentRegenerationService.Origin.CONSULTANT);

        return "Started regenerating. Job id: " + job.getId() + ", status: " + job.getStatus()
            + ". This only produces a draft — nothing changes until the client reviews and approves it from their Inbox.";
    }

    private static String label(String direction) {
        String d = direction.toLowerCase();
        return Character.toUpperCase(d.charAt(0)) + d.substring(1);
    }

    /** {@code feedback} is optional — omitted or blank just means "regenerate with no specific
     *  steering", matching the Live Dashboard's own optional feedback field. {@code direction} is
     *  optional too: blank means the client's chosen direction. */
    public record RegenerateInput(String feedback, String direction) {
        public RegenerateInput(String feedback) { this(feedback, null); }
    }
}
