package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.PlanChangeService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;

/**
 * The productOptions widget's "Switch to" action: a signed-in subscriber moves to another plan of
 * the same product. The plan they have, the subscription and the price all come from the server;
 * the request names only the product and the option wanted. 401 signed out, 400 when refused.
 */
@RestController
@RequiredArgsConstructor
public class PlanChangeController {

    private final PlanChangeService planChanges;
    private final ClientAuthHelper clientAuthHelper;

    public record ChangeRequest(String productId, String optionId) {}

    @PostMapping("/api/client/plan-change")
    public ResponseEntity<?> change(@RequestBody ChangeRequest body, HttpServletRequest req) {
        Optional<String> client = clientAuthHelper.resolve(req).map(ClientUser::getId);
        if (client.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Sign in to change your plan"));
        }
        if (body == null || blank(body.productId()) || blank(body.optionId())) {
            return ResponseEntity.badRequest().body(Map.of("message", "productId and optionId are required"));
        }
        try {
            return ResponseEntity.ok(planChanges.change(client.get(), body.productId(), body.optionId()));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "No such plan"));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("message", e.getMessage()));
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
