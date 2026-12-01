package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.service.ClientGrantAdminService;
import ai.genesisbrands.service.ClientGrantAdminService.CompResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** Admin-only: comp a plan to a client without payment, list and revoke grants. */
@RestController
@RequestMapping("/api/admin/clients/grants")
@RequiredArgsConstructor
@Tag(name = "Client grants (admin)")
public class ClientGrantAdminController {

    private final ClientGrantAdminService service;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    public record CompRequest(String clientEmail, String clientUserId, String grantKey,
                              Integer expiresInDays, String note) {}

    private boolean isAdmin(HttpServletRequest req) {
        return adminAuth.isAdminRequest(req) || adminSession.hasValidSession(req);
    }

    @PostMapping
    @Operation(summary = "Grant a client a plan or package without payment (idempotent per active grant key)")
    public ResponseEntity<Map<String, Object>> comp(@RequestBody CompRequest body, HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        CompResult r = service.comp(body.clientEmail(), body.clientUserId(), body.grantKey(),
            body.expiresInDays(), body.note(), "admin");
        return ResponseEntity.status(r.created() ? HttpStatus.CREATED : HttpStatus.OK)
            .body(Map.of("created", r.created(), "grant", r.grant()));
    }

    @GetMapping
    @Operation(summary = "List a client's grants")
    public ResponseEntity<List<ClientGrant>> list(@RequestParam(required = false) String clientEmail,
                                                  @RequestParam(required = false) String clientUserId,
                                                  HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(service.list(clientEmail, clientUserId));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Revoke a grant by id")
    public ResponseEntity<Void> revoke(@PathVariable String id, HttpServletRequest req) {
        if (!isAdmin(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        service.revoke(id, "admin");
        return ResponseEntity.noContent().build();
    }
}
