package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Starts the regeneration the Consultant proposed (see {@link ConsultantRegenerationToolProvider})
 * once the client presses Confirm on its card. Every check runs again here, at confirm time:
 * the engagement must still be this client's, the direction still owned, and a run still left
 * ({@link AgentRegenerationService#requestRegeneration} enforces the last two).
 */
@Component
public class RegenerationActionHandler implements ConsultantActionHandler {

    public static final String TYPE = "regenerate";

    private final AgentRegenerationService regeneration;
    private final EngagementRepository engagements;

    public RegenerationActionHandler(AgentRegenerationService regeneration, EngagementRepository engagements) {
        this.regeneration = regeneration;
        this.engagements = engagements;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String perform(String clientUserId, Map<String, String> params) {
        String engagementId = params.get("engagementId");
        Engagement e = engagementId == null ? null : engagements.findById(engagementId).orElse(null);
        if (e == null || !clientUserId.equals(e.getClientUserId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "That brand could not be found.");
        }
        String agentId = params.get("agentId");
        regeneration.requestRegeneration(engagementId, params.get("direction"), agentId,
            params.get("feedback"), clientUserId, AgentRegenerationService.Origin.CONSULTANT);
        return "Started. Your new " + thing(agentId) + " draft will be in your Inbox in a few minutes"
            + ", ready for you to approve or reject.";
    }

    /** Plain name of what an agent makes, for the card. */
    static String thing(String agentId) {
        return switch (agentId == null ? "" : agentId) {
            case "copy" -> "brand words";
            case "visual-identity" -> "colours and fonts";
            case "logo" -> "logo";
            case "playbook" -> "brand playbook";
            case "brand-book" -> "brand book";
            default -> "brand asset";
        };
    }

    /**
     * {cost, blockedReason} for one improvement run. blockedReason is null when the client can
     * confirm. With quotas off, nothing is counted, so the card states no number.
     */
    static String[] cost(AbilityEntitlements abilities, String clientUserId) {
        if (abilities == null || !abilities.isEnforced()) {
            return new String[] { "Uses one improvement run", null };
        }
        AbilityEntitlements.QuotaStatus q = abilities.quotaStatus(clientUserId);
        if (q.tierKey() == null) {
            return new String[] { "Needs a plan", "Improvements need an active plan." };
        }
        if (q.improvementRunsRemaining() <= 0) {
            return new String[] { "No improvement runs left", "You have used all " + q.improvementRunsPerMonth()
                + " improvement runs for this month. They reset next month." };
        }
        long left = q.improvementRunsRemaining();
        return new String[] { "Uses 1 of your " + left + " improvement run" + (left == 1 ? "" : "s") + " left this month", null };
    }
}
