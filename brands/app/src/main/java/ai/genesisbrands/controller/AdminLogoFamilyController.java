package ai.genesisbrands.controller;

import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.service.LogoFamilyBackfillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Admin-only: gives delivered engagements their logo family. Deterministic, never calls a model. */
@RestController
@RequestMapping("/api/admin/engagements")
@RequiredArgsConstructor
@Tag(name = "Engagements (admin)")
public class AdminLogoFamilyController {

    private final LogoFamilyBackfillService backfill;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    @PostMapping("/logo-family-backfill")
    @Operation(summary = "Render the logo family for PAID+DONE engagements that lack one (dry run by default)")
    public LogoFamilyBackfillService.Report run(@RequestParam(defaultValue = "true") boolean dryRun,
                                                @RequestParam(required = false) String engagementId,
                                                @RequestParam(defaultValue = "false") boolean allDirections,
                                                @RequestParam(defaultValue = "false") boolean redo,
                                                HttpServletRequest req) {
        if (!adminAuth.isAdminRequest(req) && !adminSession.hasValidSession(req)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Admin credentials required");
        }
        return backfill.run(dryRun, engagementId, allDirections, redo);
    }
}
