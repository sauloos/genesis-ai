package ai.genesisbrands.service;

import ai.genesisbrands.agent.copy.CopyAgent;
import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Lets the customer Consultant change the words that say what the client does (the descriptor
 * under their name). The tool proposes; the client confirms on a card, and this class, as the
 * card's handler, starts the job. No model is called, so it costs nothing. Without an action
 * store the tool starts the job directly, like the regeneration tools.
 */
@Component
public class ConsultantBrandNameTools implements ConsultantToolProvider, ConsultantActionHandler {

    static final String TYPE = "set-descriptor";
    private static final String ENGAGEMENT_PREFIX = "engagement:";

    private final AgentRegenerationService regeneration;
    private final EngagementRepository engagements;
    private final DirectionEntitlements entitlements;
    private final ObjectProvider<ConsultantActions> actions;

    public ConsultantBrandNameTools(AgentRegenerationService regeneration, EngagementRepository engagements,
                                    DirectionEntitlements entitlements, ObjectProvider<ConsultantActions> actions) {
        this.regeneration = regeneration;
        this.engagements = engagements;
        this.entitlements = entitlements;
        this.actions = actions;
    }

    /**
     * @param descriptor two to four plain words for what the business does, e.g. "Coffee Roasters"
     * @param fullName   the brand name and descriptor as one name in running text, never saying a word
     *                   twice ("One Way Coffee Roasters"); optional
     */
    public record SetDescriptorInput(String descriptor, String fullName) {}

    @Override
    public List<ToolCallback> toolsFor(String subjectId) {
        if (subjectId == null || !subjectId.startsWith(ENGAGEMENT_PREFIX)) return List.of();
        String engagementId = subjectId.substring(ENGAGEMENT_PREFIX.length());
        return List.of(FunctionToolCallback
            .builder("set_descriptor", (SetDescriptorInput in) -> propose(engagementId, in))
            .description("Change the client's descriptor: the two to four words under their brand name that say what they do"
                + " (e.g. \"Coffee Roasters\"), used on signs, labels, business cards, the brand book and the logo"
                + " version with descriptor. Use one of the proposed options or the client's own words; never a tagline,"
                + " never only the brand name again, never a company suffix such as Ltd. The descriptor is read as its own line"
                + " under the name, so keep it a complete phrase even when it shares a word with the name (\"Coffee Roasters\""
                + " under \"One Way Coffee\", not \"Roasters\"). Also give fullName: the name and descriptor written as one"
                + " name in text, never saying a word twice (\"One Way Coffee Roasters\"). Free. The client confirms before"
                + " anything changes.")
            .inputType(SetDescriptorInput.class)
            .build());
    }

    private String propose(String engagementId, SetDescriptorInput in) {
        String words = clean(in == null ? null : in.descriptor());
        if (words == null) return "That is not usable as a descriptor. Ask for two to four plain words, up to 40 characters.";
        Engagement e = engagements.findById(engagementId).orElse(null);
        if (e == null || e.getStatus() != Engagement.Status.DONE) return "The client's brand is not finished yet, so this cannot change now.";
        String direction = e.getChosenDirection();
        if (direction == null || direction.isBlank()) return "The client has not chosen a direction yet. They need to choose one first.";
        if (!entitlements.owns(e, direction)) return "The client's chosen direction is not in their package, so it cannot be changed.";

        ConsultantActions store = actions == null ? null : actions.getIfAvailable();
        if (store != null && e.getClientUserId() != null) {
            Map<String, String> params = new TreeMap<>();
            params.put("engagementId", engagementId);
            params.put("descriptor", words);
            String full = CopyAgent.tidyFullName(in.fullName());
            if (full != null) params.put("fullName", full);
            store.propose(e.getClientUserId(), new ConsultantActions.Proposal(TYPE,
                "Use “" + words + "” to say what you do?",
                "Your brand book and logo files will be updated with these words. It takes about a minute.",
                "Free", null, null, null, params));
            return "A confirmation card is now shown under your reply. Nothing has changed yet: tell the client in one short"
                + " sentence to press Confirm on the card. Do not call this tool again for the same request.";
        }
        AgentRegenerationJob job = start(e, words, in.fullName());
        return "Started. Job id: " + job.getId() + ". The brand book and logo files will use “" + words + "” in about a minute.";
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
        String words = clean(params.get("descriptor"));
        if (words == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Those words cannot be used.");
        String direction = e.getChosenDirection();
        if (direction == null || !entitlements.owns(e, direction)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Choose a direction first.");
        }
        start(e, words, params.get("fullName"));
        return "Started. Your brand book and logo files will say “" + words + "” in about a minute.";
    }

    private AgentRegenerationJob start(Engagement e, String words, String fullName) {
        AgentRegenerationJob job = regeneration.queueDescriptor(e.getId(), e.getChosenDirection(), words, fullName);
        regeneration.applyDescriptor(job.getId());
        return job;
    }

    /** Tidied words fit for a sign, or null. */
    static String clean(String raw) {
        String t = CopyAgent.tidyDescriptor(raw);
        if (t == null || t.chars().noneMatch(Character::isLetter) || t.contains("<") || t.contains(">")) return null;
        return t;
    }
}
