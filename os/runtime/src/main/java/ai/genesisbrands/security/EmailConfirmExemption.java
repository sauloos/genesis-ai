package ai.genesisbrands.security;

import org.springframework.stereotype.Component;

/**
 * The confirmation link is opened from a mail client, which cannot attach the shared API key.
 * The endpoint checks its own signed, expiring token.
 */
@Component
public class EmailConfirmExemption implements ApiKeyExemption {
    @Override
    public boolean exempts(String path) {
        return "/api/auth/confirm-email".equals(path);
    }
}
