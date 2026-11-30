package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientDecision;
import ai.genesisbrands.service.ClientDecisionService;
import ai.genesisbrands.service.DecisionVerdict;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * One list of everything the signed-in client has to decide on, merged from every
 * {@link ai.genesisbrands.service.ClientDecisionProvider}. Instantiated only by
 * {@link ai.genesisbrands.config.ClientDecisionConfiguration}, never by component scan.
 */
@RestController
@RegisteredByConfiguration
@RequestMapping("/api/client/decisions")
@RequiredArgsConstructor
@Tag(name = "Client decisions", description = "Everything waiting for the client's approval, in one list")
public class ClientDecisionController {

    private final ClientDecisionService service;
    private final ClientAuthHelper clientAuthHelper;

    /** Optional body of approve and reject. */
    public record Decision(String feedback) {}

    @GetMapping
    @Operation(summary = "Pending decisions, newest first")
    public List<ClientDecision> list(HttpServletRequest req) {
        return service.pending(clientUserId(req));
    }

    @GetMapping("/count")
    @Operation(summary = "How many decisions are waiting")
    public Map<String, Integer> count(HttpServletRequest req) {
        return Map.of("pending", service.pendingCount(clientUserId(req)));
    }

    @PostMapping("/{id}/approve")
    public Map<String, Object> approve(@PathVariable String id, @RequestBody(required = false) Decision body, HttpServletRequest req) {
        return decide(id, DecisionVerdict.APPROVE, body, req);
    }

    @PostMapping("/{id}/reject")
    public Map<String, Object> reject(@PathVariable String id, @RequestBody(required = false) Decision body, HttpServletRequest req) {
        return decide(id, DecisionVerdict.REJECT, body, req);
    }

    private Map<String, Object> decide(String id, DecisionVerdict verdict, Decision body, HttpServletRequest req) {
        service.decide(clientUserId(req), id, verdict, body == null ? null : body.feedback());
        return Map.of("id", id, "verdict", verdict.name());
    }

    private String clientUserId(HttpServletRequest req) {
        return clientAuthHelper.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }
}
