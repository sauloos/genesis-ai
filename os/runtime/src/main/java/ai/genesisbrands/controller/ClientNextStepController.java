package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.platform.RegisteredByConfiguration;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.ClientNextStep;
import ai.genesisbrands.service.ClientNextStepService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** What the signed-in client should do next. Instantiated only by ClientNextStepConfiguration. */
@RestController
@RegisteredByConfiguration
@RequestMapping("/api/client/next-steps")
@RequiredArgsConstructor
@Tag(name = "Client next steps", description = "Suggested next actions, merged from every module")
public class ClientNextStepController {

    private final ClientNextStepService service;
    private final ClientAuthHelper clientAuthHelper;

    @GetMapping
    @Operation(summary = "Next steps, most important first")
    public List<ClientNextStep> list(@RequestParam(defaultValue = "3") int limit, HttpServletRequest req) {
        String id = clientAuthHelper.resolve(req).map(ClientUser::getId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required"));
        return service.nextSteps(id, limit);
    }
}
