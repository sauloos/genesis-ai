package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.UnfinishedFlows;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * The signed-in client's own flows: which ones they started answering and left, so the account
 * menu can offer "Continue" from any page. Never returns a session token, only where to go; the
 * flow page itself puts the client back in their session (see PublicFlowRuntimeService.start).
 */
@RestController
@RequestMapping("/api/client/flows")
@RequiredArgsConstructor
@Tag(name = "Client Flows", description = "The signed-in client's unfinished flows")
public class ClientFlowsController {

    private final UnfinishedFlows unfinishedFlows;
    private final ClientAuthHelper clientAuthHelper;

    @GetMapping("/unfinished")
    @Operation(summary = "List the signed-in client's unfinished flows, newest first")
    public List<UnfinishedFlows.Unfinished> unfinished(HttpServletRequest req) {
        String clientUserId = clientAuthHelper.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
        return unfinishedFlows.forClient(clientUserId);
    }

    /** Where the page's own session is: still answering questions, or past them. */
    public record Here(boolean answering) {}

    @GetMapping("/here")
    @Operation(summary = "Whether the client's session with this resume key is on a page that asks questions")
    public Here here(@RequestParam String key, HttpServletRequest req) {
        String clientUserId = clientAuthHelper.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
        return unfinishedFlows.answering(clientUserId, key).map(Here::new)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such session"));
    }
}
