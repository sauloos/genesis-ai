package ai.genesisbrands.controller;

import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.service.FlowShellService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.NoSuchElementException;
import java.util.function.Supplier;

/** Admin API for a flow's shell widgets, the same shape as /api/admin/pages/{id}/widgets. */
@RestController
@RequestMapping("/api/admin/page-flows/{flowId}/shell-widgets")
@RequiredArgsConstructor
public class FlowShellController {

    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;
    private final FlowShellService shellService;

    @GetMapping
    public ResponseEntity<?> list(@PathVariable String flowId, HttpServletRequest req) {
        if (!authorized(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(shellService.list(flowId));
    }

    @PostMapping
    public ResponseEntity<?> create(@PathVariable String flowId, @RequestBody PageWidgetController.CreateWidgetRequest body, HttpServletRequest req) {
        if (!authorized(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return run(() -> shellService.create(flowId, body.slotKey(), body.widgetType(), body.label(), body.configJson()));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable String flowId, @PathVariable String id, @RequestBody PageWidgetController.UpdateWidgetRequest body, HttpServletRequest req) {
        if (!authorized(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return run(() -> shellService.update(flowId, id, body.slotKey(), body.orderInSlot(), body.label(), body.configJson()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> delete(@PathVariable String flowId, @PathVariable String id, HttpServletRequest req) {
        if (!authorized(req)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        try {
            shellService.delete(flowId, id);
            return ResponseEntity.noContent().build();
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new PageWidgetController.ErrorResponse(e.getMessage()));
        }
    }

    private ResponseEntity<?> run(Supplier<Object> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new PageWidgetController.ErrorResponse(e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new PageWidgetController.ErrorResponse(e.getMessage()));
        }
    }

    private boolean authorized(HttpServletRequest req) {
        return adminAuth.isAdminRequest(req) || adminSession.hasValidSession(req);
    }
}
