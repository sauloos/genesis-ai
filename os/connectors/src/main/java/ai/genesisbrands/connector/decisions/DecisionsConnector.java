package ai.genesisbrands.connector.decisions;

import ai.genesisbrands.connector.auth.ConnectorPrincipal;
import ai.genesisbrands.connector.mcp.ClientToolContributor;
import ai.genesisbrands.connector.mcp.McpTool;
import ai.genesisbrands.service.ClientDecision;
import ai.genesisbrands.service.ClientDecisionService;
import ai.genesisbrands.service.DecisionVerdict;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static ai.genesisbrands.connector.mcp.McpTool.schema;
import static ai.genesisbrands.connector.mcp.McpTool.string;
import static ai.genesisbrands.connector.mcp.McpToolsets.optionalText;
import static ai.genesisbrands.connector.mcp.McpToolsets.text;

/**
 * The client's one list of decisions over the connectors gateway: REST under
 * {@code /api/connect/decisions} and tools on the all-agents MCP server. Both act only for
 * the client the connector key belongs to, and behave as {@code /api/client/decisions} does.
 */
public final class DecisionsConnector {

    private DecisionsConnector() {}

    /** Optional body of approve and reject. */
    public record Decision(String feedback) {}

    @RestController
    @RequestMapping("/api/connect/decisions")
    @Tag(name = "Decisions connector")
    public static class Rest {

        private final ObjectProvider<ClientDecisionService> service;

        public Rest(ObjectProvider<ClientDecisionService> service) {
            this.service = service;
        }

        @GetMapping
        @Operation(summary = "Everything waiting for your approval, newest first")
        public List<ClientDecision> list(HttpServletRequest req) {
            return required(service).pending(client(req));
        }

        @PostMapping("/{id}/approve")
        public Map<String, Object> approve(@PathVariable String id, @RequestBody(required = false) Decision body,
                                           HttpServletRequest req) {
            return decide(service, client(req), id, DecisionVerdict.APPROVE, body == null ? null : body.feedback());
        }

        @PostMapping("/{id}/reject")
        public Map<String, Object> reject(@PathVariable String id, @RequestBody(required = false) Decision body,
                                          HttpServletRequest req) {
            return decide(service, client(req), id, DecisionVerdict.REJECT, body == null ? null : body.feedback());
        }

        private static String client(HttpServletRequest req) {
            return ConnectorPrincipal.from(req).clientUserId();
        }
    }

    @Component
    public static class Tools implements ClientToolContributor {

        private final ObjectProvider<ClientDecisionService> service;

        public Tools(ObjectProvider<ClientDecisionService> service) {
            this.service = service;
        }

        @Override
        public List<McpTool> tools(String client) {
            ClientDecisionService decisions = service.getIfAvailable();
            if (decisions == null) return List.of();
            Map<String, Object> idSchema = schema(Map.of(
                "decisionId", string("The decision's id, from decisions_list"),
                "feedback", string("Optional note")), "decisionId");
            return List.of(
                new McpTool("decisions_list",
                    "List everything waiting for your approval, such as a new logo draft or a post from a standing agent, newest first.",
                    schema(Map.of()), args -> decisions.pending(client)),
                new McpTool("decisions_approve", "Approve one thing waiting in your Inbox.", idSchema,
                    args -> decide(service, client, text(args, "decisionId"), DecisionVerdict.APPROVE, optionalText(args, "feedback"))),
                new McpTool("decisions_reject", "Reject one thing waiting in your Inbox.", idSchema,
                    args -> decide(service, client, text(args, "decisionId"), DecisionVerdict.REJECT, optionalText(args, "feedback"))));
        }
    }

    static ClientDecisionService required(ObjectProvider<ClientDecisionService> service) {
        ClientDecisionService s = service.getIfAvailable();
        if (s == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Decisions are not offered here");
        return s;
    }

    static Map<String, Object> decide(ObjectProvider<ClientDecisionService> service, String client, String id,
                                      DecisionVerdict verdict, String feedback) {
        required(service).decide(client, id, verdict, feedback);
        return Map.of("id", id, "verdict", verdict.name());
    }
}
