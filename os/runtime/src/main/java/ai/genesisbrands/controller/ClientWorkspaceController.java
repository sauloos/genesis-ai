package ai.genesisbrands.controller;

import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientVariantChooser;
import ai.genesisbrands.service.ClientWorkItem;
import ai.genesisbrands.service.ClientWorkspaceProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;

import org.springframework.http.HttpStatus;

/**
 * Generic REST facade over whatever {@link ClientWorkspaceProvider} the tenant registers —
 * backs the core {@code dashboardAssets}/{@code dashboardAgents} widgets. Instantiated only
 * via the {@code clientWorkspaceController} @Bean in
 * {@link ai.genesisbrands.config.ClientWorkspaceConfiguration}, never by component scan —
 * see {@link ai.genesisbrands.controller.ConsultantController}'s doc comment for why this
 * split is load-bearing (packaged-jar scan-order sensitivity of @ConditionalOnBean on a
 * scanned class) and both {@code GenesisAiApplication} and {@code GenesisOsApplication}
 * exclude this class from scanning for the same reason.
 */
@RestController
@RegisteredByConfiguration
@RequestMapping("/api/client/workspace")
@RequiredArgsConstructor
@Tag(name = "Client Workspace", description = "Generic client deliverables listing, backing the dashboard widgets")
public class ClientWorkspaceController {

    private final ClientWorkspaceProvider provider;
    private final ClientAuthHelper clientAuthHelper;
    private final ClientVariantChooser chooser;
    private final ClientUserRepository users;

    @GetMapping
    @Operation(summary = "List the signed-in client's work items")
    public List<ClientWorkItem> mine(HttpServletRequest req) {
        return provider.listMine(requireClientUserId(req));
    }

    @GetMapping("/spaces")
    @Operation(summary = "List the signed-in client's workspaces (for Genesis Brands, their brands)")
    public List<ClientWorkspaceProvider.Space> spaces(HttpServletRequest req) {
        return provider.spaces(requireClientUserId(req));
    }

    public record SwitchRequest(String id) {}

    @PutMapping("/spaces/active")
    @Operation(summary = "Switch the signed-in client to one of their own workspaces")
    public List<ClientWorkspaceProvider.Space> switchSpace(@RequestBody SwitchRequest body, HttpServletRequest req) {
        ClientUser user = clientAuthHelper.resolve(req)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
        String id = body == null ? null : body.id();
        // Only an id the provider lists for this client is accepted; nothing the caller names is trusted.
        boolean own = id != null && provider.spaces(user.getId()).stream().anyMatch(s -> s.id().equals(id));
        if (!own) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such workspace");
        user.setActiveWorkspaceId(id);
        user.setActiveWorkspaceAt(Instant.now());
        users.save(user);
        return provider.spaces(user.getId());
    }

    @GetMapping("/{workItemId}/variants/{variantKey}/versions/{versionNumber}")
    @Operation(summary = "Load an archived snapshot of one variant")
    public ClientWorkItem.Variant version(
        @PathVariable String workItemId,
        @PathVariable String variantKey,
        @PathVariable int versionNumber,
        HttpServletRequest req
    ) {
        return provider.loadVersion(workItemId, variantKey, versionNumber, requireClientUserId(req))
            .orElseThrow(() -> new NoSuchElementException("Version not found: " + versionNumber));
    }

    @PostMapping("/{workItemId}/variants/{variantKey}/versions/{versionNumber}/restore")
    @Operation(summary = "Make an archived version of one variant current again")
    public void restore(
        @PathVariable String workItemId,
        @PathVariable String variantKey,
        @PathVariable int versionNumber,
        HttpServletRequest req
    ) {
        String clientUserId = requireClientUserId(req);
        try {
            provider.restoreVersion(workItemId, variantKey, versionNumber, clientUserId);
        } catch (UnsupportedOperationException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Restoring versions is not offered here");
        }
    }

    @PostMapping("/{workItemId}/variants/{variantKey}/choose")
    @Operation(summary = "Choose which variant of a work item is the client's own")
    public ClientWorkItem choose(
        @PathVariable String workItemId,
        @PathVariable String variantKey,
        HttpServletRequest req
    ) {
        if (chooser == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Choosing is not offered here");
        }
        return chooser.choose(workItemId, variantKey, requireClientUserId(req));
    }

    private String requireClientUserId(HttpServletRequest req) {
        return clientAuthHelper.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
    }
}
