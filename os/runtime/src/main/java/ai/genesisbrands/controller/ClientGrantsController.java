package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientGrantsProvider;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** What the signed-in client already owns, as grant keys. 401 when signed out; an app without a
 *  {@link ClientGrantsProvider} answers an empty list. */
@RestController
@RequestMapping("/api/client/grants")
@RequiredArgsConstructor
@Tag(name = "Client Grants", description = "Keys of what the signed-in client already owns")
public class ClientGrantsController {

    private final ObjectProvider<ClientGrantsProvider> provider;
    private final ClientAuthHelper clientAuthHelper;

    @GetMapping
    @Operation(summary = "The signed-in client's owned grant keys")
    public ResponseEntity<Map<String, Object>> mine(HttpServletRequest req) {
        String clientUserId = clientAuthHelper.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
        return ResponseEntity.ok().cacheControl(CacheControl.noCache().cachePrivate())
            .body(view(provider.getIfAvailable(), clientUserId));
    }

    static Map<String, Object> view(ClientGrantsProvider p, String clientUserId) {
        Set<String> keys = p == null ? null : p.ownedKeys(clientUserId);
        return Map.of("keys", new TreeSet<>(keys == null ? Set.<String>of() : keys));
    }
}
