package ai.genesisbrands.controller;

import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.ConversationMessage;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.AgentCatalogService;
import ai.genesisbrands.service.ClientOwnSubjectResolver;
import ai.genesisbrands.service.ConsultantAccessGuard;
import ai.genesisbrands.service.ConsultantActions;
import ai.genesisbrands.service.ConsultantAssetContextProvider;
import ai.genesisbrands.service.ConsultantQuotaGuard;
import ai.genesisbrands.service.ConsultantService;
import ai.genesisbrands.service.ConversationSummary;
import org.springframework.lang.Nullable;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Optional;

/**
 * Customer-facing Consultant chat: the logged-in client's own consultant, grounded in the
 * subject the tenant's {@link ClientOwnSubjectResolver} derives from the session — never in
 * a subject id the client supplies. Deliberately takes no id in the URL or body.
 * A separate controller from {@link ConsultantController} (the admin/Playground "pure
 * consultant" facade) so that facade's client-suppliable {@code {id}} path param is never
 * reachable from this customer surface. Registered only when the tenant provides a
 * {@link ClientOwnSubjectResolver} (see {@code ConsultantServiceConfiguration}).
 */
@RestController
@RegisteredByConfiguration
@RequestMapping("/api/client/consultant")
@RequiredArgsConstructor
@Tag(name = "Client Consultant", description = "Customer-aware consultant chat, scoped to the logged-in client's own brand")
public class ClientConsultantController {

    private static final String CONSULTANT_AGENT_ID = "consultant";

    private final ConsultantService consultant;
    private final ClientAuthHelper clientAuthHelper;
    private final ClientOwnSubjectResolver subjectResolver;
    private final AgentCatalogService catalogService;
    @Nullable private final ConsultantQuotaGuard quotaGuard;
    @Nullable private final List<ConsultantAssetContextProvider> assetContextProviders;
    @Nullable private final ConsultantActions actions;
    @Nullable private final ConsultantAccessGuard accessGuard;

    /** Open action cards (e.g. a regeneration the Consultant proposed) waiting for the client. */
    @GetMapping("/actions")
    public List<ConsultantActions.Card> actions(HttpServletRequest req) {
        ClientUser client = signedIn(req);
        return actions == null ? List.of() : actions.pending(client.getId());
    }

    /** The client presses Confirm: runs the proposed action once. */
    @PostMapping("/actions/{id}/confirm")
    public ConsultantActions.Card confirmAction(@PathVariable String id, HttpServletRequest req) {
        ClientUser client = signedIn(req);
        if (actions == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return actions.confirm(client.getId(), id);
    }

    @PostMapping("/actions/{id}/decline")
    public ConsultantActions.Card declineAction(@PathVariable String id, HttpServletRequest req) {
        ClientUser client = signedIn(req);
        if (actions == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return actions.decline(client.getId(), id);
    }

    /** One-tap questions for an empty chat, about the client's own (server-resolved) brand. */
    @GetMapping("/suggestions")
    @Operation(summary = "Questions worth asking your consultant, shown when a chat is empty")
    public List<String> suggestions(HttpServletRequest req) {
        return consultant.suggestedPrompts(resolveSubjectId(signedIn(req)));
    }

    private ClientUser signedIn(HttpServletRequest req) {
        ClientUser client = clientAuthHelper.resolve(req)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
        requireAccess(client);
        return client;
    }

    /** Server-side gate: a client the tenant says may not use the Consultant (e.g. before purchase) gets a 403. */
    private void requireAccess(ClientUser client) {
        if (accessGuard != null) accessGuard.requireAccess(client.getId());
    }

    /** Lets the dock ask, without error noise, whether to show itself. */
    @GetMapping("/access")
    public java.util.Map<String, Boolean> access(HttpServletRequest req) {
        ClientUser client = clientAuthHelper.resolve(req)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
        return java.util.Map.of("allowed", accessGuard == null || accessGuard.allowed(client.getId()));
    }

    @PostMapping(
        value = "/chat",
        consumes = MediaType.APPLICATION_JSON_VALUE,
        produces = MediaType.TEXT_EVENT_STREAM_VALUE
    )
    @Operation(summary = "Send a message to your own consultant — returns a streaming SSE response, grounded in your brand.")
    public Flux<String> chat(@RequestBody ChatRequest req, HttpServletRequest servletReq) {
        ClientUser client = signedIn(servletReq);
        if (quotaGuard != null) quotaGuard.requireRound(client.getId());
        String subjectId = resolveSubjectId(client);
        String assetContext = assetContext(client.getId(), req.assetRef());
        return consultant.chat(subjectId, req.conversationId(), req.message(), assetContext, List.of(), ConversationMessage.Source.CUSTOMER, client.getId());
    }

    /**
     * The brand-kit item the client is asking about, resolved against their own library (never
     * trusted from the request beyond its opaque id). Null when there is no ref or no such item,
     * and the chat then carries on without it.
     */
    private String assetContext(String clientUserId, String assetRef) {
        if (assetRef == null || assetRef.isBlank() || assetRef.length() > 200 || assetContextProviders == null) return null;
        for (ConsultantAssetContextProvider p : assetContextProviders) {
            Optional<ConsultantAssetContextProvider.AssetContext> found;
            try {
                found = p.describe(clientUserId, assetRef.trim());
            } catch (RuntimeException e) {
                continue;
            }
            if (found.isPresent()) {
                return "The client is asking about this item from their brand kit (\"" + found.get().label() + "\"). "
                    + "Answer about it, and when they want changes, refine it rather than starting over.\n\n"
                    + found.get().text();
            }
        }
        return null;
    }

    // conversationId is client-supplied (frontend generates it via crypto.randomUUID() for a
    // new chat) but this is safe: every read/write below is also scoped by subjectId, which is
    // always resolved server-side from the session — a guessed/collided conversationId under a
    // different subjectId simply matches zero rows, never another client's data.
    @GetMapping("/conversations")
    @Operation(summary = "List this client's own past consultant conversations")
    public List<ConversationSummary> conversations(HttpServletRequest req) {
        String subjectId = resolveSubjectId(req);
        return consultant.listConversations(subjectId, ConversationMessage.Source.CUSTOMER);
    }

    @GetMapping("/conversations/{conversationId}/messages")
    @Operation(summary = "Get the messages of one of this client's own past conversations")
    public List<ConversationMessage> conversationMessages(@PathVariable String conversationId, HttpServletRequest req) {
        String subjectId = resolveSubjectId(req);
        return consultant.history(subjectId, conversationId, ConversationMessage.Source.CUSTOMER);
    }

    /** Resolves the caller's own subject server-side via the tenant's resolver — never from a
     *  client-supplied id. 409 when the tenant has nothing to ground the consultant in yet. */
    private String resolveSubjectId(HttpServletRequest req) {
        catalogService.requireAvailableForLiveView(CONSULTANT_AGENT_ID);
        return resolveSubjectId(signedIn(req));
    }

    private String resolveSubjectId(ClientUser client) {
        catalogService.requireAvailableForLiveView(CONSULTANT_AGENT_ID);
        return subjectResolver.resolveOwnSubjectId(client)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "No consultant subject is available for this account yet"));
    }

    /** {@code assetRef} is optional: the opaque id of a brand-kit item this turn is about. */
    public record ChatRequest(String conversationId, String message, String assetRef) {
        public ChatRequest(String conversationId, String message) { this(conversationId, message, null); }
    }
}
