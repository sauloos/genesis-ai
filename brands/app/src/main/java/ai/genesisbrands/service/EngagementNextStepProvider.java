package ai.genesisbrands.service;

import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.EngagementRepository;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Genesis Brands' next steps, from the client's newest engagement: start a brand, wait for it,
 * choose a direction, then download the brand book. Plain wording, client-facing.
 */
@Component
public class EngagementNextStepProvider implements ClientNextStepProvider {

    private final EngagementRepository engagementRepo;

    public EngagementNextStepProvider(EngagementRepository engagementRepo) {
        this.engagementRepo = engagementRepo;
    }

    @Override
    public List<ClientNextStep> nextSteps(String clientUserId) {
        Engagement latest = engagementRepo.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId).stream()
            .findFirst().orElse(null);
        if (latest == null || latest.getStatus() == Engagement.Status.FAILED) {
            return List.of(new ClientNextStep("start-brand", "Start your brand",
                "Answer a few questions and we'll create three brand directions for you.", 60,
                "Get started", "/get-started", "brand"));
        }
        return switch (latest.getStatus()) {
            case PENDING, RUNNING -> List.of(new ClientNextStep("brand-in-progress", "Your brand is being made",
                "We're working on it now. You'll find it here when it's ready.", 50, null, null, "brand"));
            case DONE -> latest.getChosenDirection() == null || latest.getChosenDirection().isBlank()
                ? List.of(new ClientNextStep("choose-direction", "Choose your direction",
                    "Your brand is ready. Look through the options and pick the one that feels right.", 70,
                    "See your directions", "/live/deliverables", "brand"))
                : List.of(new ClientNextStep("download-brand-book", "Download your brand book",
                    "Your logo, colours, fonts and words, all in one place.", 40,
                    "Open your brand", "/live/deliverables", "brand"));
            default -> List.of();
        };
    }
}
