package ai.genesisbrands.controller;

import ai.genesisbrands.service.ClientAuthService;
import ai.genesisbrands.service.PasswordResetService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ClientAuthControllerPasswordResetTest {

    private PasswordResetService reset;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        reset = mock(PasswordResetService.class);
        mvc = MockMvcBuilders.standaloneSetup(new ClientAuthController(mock(ClientAuthService.class), reset,
            mock(ai.genesisbrands.service.EmailConfirmationService.class))).build();
    }

    @Test
    void request_always202WithSameBody() throws Exception {
        mvc.perform(post("/api/auth/password-reset/request").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"known@example.com\"}"))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("accepted"));

        doThrow(new RuntimeException("boom")).when(reset).requestReset(eq("broken@example.com"), any(), any());
        mvc.perform(post("/api/auth/password-reset/request").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"broken@example.com\"}"))
            .andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("accepted"));
    }

    @Test
    void confirm_okAndRejected() throws Exception {
        mvc.perform(post("/api/auth/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"t\",\"password\":\"longenough1\"}"))
            .andExpect(status().isOk());

        doThrow(new IllegalArgumentException("This reset link is invalid or has expired. Please ask for a new one."))
            .when(reset).confirm("bad", "longenough1");
        mvc.perform(post("/api/auth/password-reset/confirm").contentType(MediaType.APPLICATION_JSON)
                .content("{\"token\":\"bad\",\"password\":\"longenough1\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").exists());
    }
}
