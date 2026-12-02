package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthFilter;
import ai.genesisbrands.service.ClientAuthService;
import ai.genesisbrands.service.EmailConfirmationService;
import ai.genesisbrands.service.PasswordResetService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ClientAuthControllerConfirmEmailTest {

    private ClientAuthService auth;
    private EmailConfirmationService confirm;
    private MockMvc mvc;
    private ClientUser user;

    @BeforeEach
    void setUp() {
        auth = mock(ClientAuthService.class);
        confirm = mock(EmailConfirmationService.class);
        mvc = MockMvcBuilders.standaloneSetup(new ClientAuthController(auth, mock(PasswordResetService.class), confirm)).build();
        user = new ClientUser();
        user.setId("u1");
        user.setEmail("maya@example.com");
        when(auth.validateSession("tok")).thenReturn(Optional.of(user));
    }

    @Test
    void goodTokenRedirectsHome() throws Exception {
        when(confirm.confirm("good")).thenReturn(Optional.of(user));
        mvc.perform(get("/api/auth/confirm-email").param("token", "good"))
            .andExpect(status().isFound()).andExpect(redirectedUrl("/live/home?emailConfirmed=1"));
    }

    @Test
    void badTokenStillRedirectsHome() throws Exception {
        when(confirm.confirm("bad")).thenReturn(Optional.empty());
        mvc.perform(get("/api/auth/confirm-email").param("token", "bad"))
            .andExpect(status().isFound()).andExpect(redirectedUrl("/live/home?emailConfirmError=1"));
        mvc.perform(get("/api/auth/confirm-email"))
            .andExpect(status().isFound()).andExpect(redirectedUrl("/live/home?emailConfirmError=1"));
    }

    @Test
    void meReportsConfirmedState() throws Exception {
        mvc.perform(get("/api/auth/me").cookie(new Cookie(ClientAuthFilter.SESSION_COOKIE, "tok")))
            .andExpect(jsonPath("$.emailConfirmed").value(false));
        user.setGoogleSub("g");
        mvc.perform(get("/api/auth/me").cookie(new Cookie(ClientAuthFilter.SESSION_COOKIE, "tok")))
            .andExpect(jsonPath("$.emailConfirmed").value(true));
    }

    @Test
    void resendNeedsSessionAndIsRateLimited() throws Exception {
        mvc.perform(post("/api/auth/confirm-email/resend")).andExpect(status().isUnauthorized());
        Cookie c = new Cookie(ClientAuthFilter.SESSION_COOKIE, "tok");
        when(confirm.resend(any(), any())).thenReturn(true, false);
        mvc.perform(post("/api/auth/confirm-email/resend").cookie(c)).andExpect(status().isAccepted());
        mvc.perform(post("/api/auth/confirm-email/resend").cookie(c)).andExpect(status().isTooManyRequests());
    }
}
