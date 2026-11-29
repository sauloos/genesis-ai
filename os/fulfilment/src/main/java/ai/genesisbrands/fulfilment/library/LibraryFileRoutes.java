package ai.genesisbrands.fulfilment.library;

import ai.genesisbrands.security.ApiKeyExemption;
import org.springframework.stereotype.Component;

import java.util.regex.Pattern;

/**
 * Library previews and downloads load through plain {@code <img src>} and download links, which
 * cannot send the shared X-Api-Key. The controller still requires the client's session and
 * serves only that client's own assets; template mockups are the same gallery art for everyone.
 */
@Component
public class LibraryFileRoutes implements ApiKeyExemption {

    private static final Pattern FILES = Pattern.compile(
        "^/api/client/(library/assets/[^/]+/(preview|files/[^/]+)|templates/[^/]+/mockup)$");

    @Override
    public boolean exempts(String path) {
        return FILES.matcher(path).matches();
    }
}
