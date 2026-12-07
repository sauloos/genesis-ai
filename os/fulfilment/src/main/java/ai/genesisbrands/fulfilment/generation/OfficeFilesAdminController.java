package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.admin.CommerceAdminGuard;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Admin: lay existing letterheads out again and give them the Word template and header and footer
 * pictures. Reports by default; changes data only with {@code dryRun=false}. No AI run is made.
 */
@RestController
@RequestMapping("/api/admin/fulfilment/office-files")
public class OfficeFilesAdminController {

    private final OfficeFilesRefresh refresh;
    private final CommerceAdminGuard admin;

    public OfficeFilesAdminController(OfficeFilesRefresh refresh, CommerceAdminGuard admin) {
        this.refresh = refresh;
        this.admin = admin;
    }

    @PostMapping("/refresh")
    public List<Map<String, Object>> refresh(@RequestParam(required = false) String clientRef,
                                             @RequestParam(defaultValue = "true") boolean dryRun,
                                             HttpServletRequest req) {
        admin.require(req);
        return refresh.refresh(clientRef, dryRun);
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(org.springframework.web.server.ResponseStatusException.class)
    public org.springframework.http.ResponseEntity<Map<String, Object>> refused(org.springframework.web.server.ResponseStatusException e) {
        return CommerceAdminGuard.error(e);
    }
}
