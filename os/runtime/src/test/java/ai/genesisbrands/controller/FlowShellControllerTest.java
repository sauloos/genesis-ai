package ai.genesisbrands.controller;

import ai.genesisbrands.model.FlowShellWidget;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.service.FlowShellService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.NoSuchElementException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FlowShellControllerTest {

    @Mock private AdminAuthHelper adminAuth;
    @Mock private AdminSessionService adminSession;
    @Mock private FlowShellService service;
    @Mock private HttpServletRequest req;

    private FlowShellController controller;

    @BeforeEach
    void setUp() {
        controller = new FlowShellController(adminAuth, adminSession, service);
    }

    private void admin() {
        when(adminAuth.isAdminRequest(req)).thenReturn(true);
    }

    @Test
    void everyEndpointRequiresAdmin() {
        when(adminAuth.isAdminRequest(req)).thenReturn(false);
        when(adminSession.hasValidSession(req)).thenReturn(false);
        var create = new PageWidgetController.CreateWidgetRequest("header", "appHeader", "", "{}");
        var update = new PageWidgetController.UpdateWidgetRequest("header", 0, "", "{}");

        assertThat(controller.list("f", req).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.create("f", create, req).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.update("f", "w", update, req).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.delete("f", "w", req).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void listReturnsTheFlowsShell() {
        admin();
        when(service.list("f")).thenReturn(List.of(new FlowShellWidget()));
        ResponseEntity<?> res = controller.list("f", req);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat((List<?>) res.getBody()).hasSize(1);
    }

    @Test
    void createMapsValidationErrorsTo400() {
        admin();
        when(service.create("f", "main", "appHeader", "", "{}")).thenThrow(new IllegalArgumentException("bad slot"));
        var res = controller.create("f", new PageWidgetController.CreateWidgetRequest("main", "appHeader", "", "{}"), req);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void deleteUnknownIs404AndKnownIs204() {
        admin();
        assertThat(controller.delete("f", "w", req).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        verify(service).delete("f", "w");
        org.mockito.Mockito.doThrow(new NoSuchElementException("nope")).when(service).delete("f", "x");
        assertThat(controller.delete("f", "x", req).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
