package ai.genesisbrands.controller;

import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.repository.AgentRegenerationJobRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Lightweight client-facing job status endpoint. Lets a client poll the outcome
 * of a regeneration job started from, for example, the Consultant thread dispatch
 * endpoint, without needing to know which engagementId the job belongs to.
 *
 * <p>The client must own the engagement that the job belongs to — the same ownership
 * check that the per-engagement regeneration endpoints enforce.
 */
@RestController
@RequestMapping("/api/client/jobs")
@RequiredArgsConstructor
public class ClientJobController {

    private final AgentRegenerationJobRepository jobRepo;
    private final EngagementRepository engagementRepo;
    private final ClientAuthHelper clientAuthHelper;

    public record JobStatus(String status, String error) {}

    @GetMapping("/{jobId}")
    public JobStatus status(@PathVariable String jobId, HttpServletRequest req) {
        ClientUser client = requireClient(req);

        AgentRegenerationJob job = jobRepo.findById(jobId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Job not found: " + jobId));

        // Verify the client owns the engagement this job belongs to.
        Engagement engagement = engagementRepo.findById(job.getEngagementId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Engagement not found"));
        if (!client.getId().equals(engagement.getClientUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not the owner of this job");
        }

        return new JobStatus(job.getStatus().name(), job.getErrorMessage());
    }

    private ClientUser requireClient(HttpServletRequest req) {
        return clientAuthHelper.resolve(req)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }
}
