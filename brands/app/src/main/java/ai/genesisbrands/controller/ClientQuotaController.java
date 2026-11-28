package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.AbilityEntitlements;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Returns the logged-in client's current quota status so the UI can show soft warnings.
 */
@RestController
@RequestMapping("/api/client/quota")
@RequiredArgsConstructor
public class ClientQuotaController {

    private final AbilityEntitlements entitlements;
    private final ClientAuthHelper clientAuthHelper;

    @GetMapping
    public AbilityEntitlements.QuotaStatus quota(HttpServletRequest req) {
        ClientUser client = clientAuthHelper.resolve(req)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        return entitlements.quotaStatus(client.getId());
    }
}
