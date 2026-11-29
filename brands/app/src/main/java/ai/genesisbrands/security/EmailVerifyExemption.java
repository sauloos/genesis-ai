package ai.genesisbrands.security;

import org.springframework.stereotype.Component;

/**
 * Exempts the email verification endpoint from the shared X-Api-Key check.
 * The verify link is opened directly by the client's browser from an email,
 * so it cannot attach an API-key header.
 * The endpoint itself validates the one-time token and enforces its own access
 * control — no additional authentication is needed.
 */
@Component
public class EmailVerifyExemption implements ApiKeyExemption {

    @Override
    public boolean exempts(String path) {
        return "/api/client/account/email/verify".equals(path);
    }
}
