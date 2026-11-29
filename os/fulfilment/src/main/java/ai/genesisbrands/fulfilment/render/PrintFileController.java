package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.security.ApiKeyExemption;
import ai.genesisbrands.service.BlobStorageService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Serves a print file to the print partner that holds its signed link (see
 * {@link SignedPrintFileLinks}). Only fulfilment asset keys are served, only while the token is
 * valid; anything else is a 404.
 */
@RestController
public class PrintFileController {

    private final PrintFileSigner signer;
    private final BlobStorageService blobs;

    public PrintFileController(PrintFileSigner signer, BlobStorageService blobs) {
        this.signer = signer;
        this.blobs = blobs;
    }

    @GetMapping(SignedPrintFileLinks.ROUTE + "{token}")
    public ResponseEntity<byte[]> file(@PathVariable String token) {
        String t = token.replaceFirst("\\.(pdf|png)$", "");
        return signer.verify(t, Instant.now())
            .map(payload -> {
                int nl = payload.indexOf('\n');
                if (nl <= 0) return null;
                String mime = payload.substring(0, nl);
                String key = payload.substring(nl + 1);
                if (!key.startsWith("fulfilment/assets/") || key.contains("..")
                    || !(mime.equals("application/pdf") || mime.equals("image/png"))) return null;
                try {
                    return ResponseEntity.ok()
                        .contentType(MediaType.parseMediaType(mime))
                        .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                        .body(blobs.download(key));
                } catch (Exception e) {
                    return null;
                }
            })
            .map(r -> (ResponseEntity<byte[]>) r)
            .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /** Partners fetch with no platform credentials; the signed token is the credential. */
    @Component
    public static class Routes implements ApiKeyExemption {
        @Override
        public boolean exempts(String path) {
            return path.startsWith(SignedPrintFileLinks.ROUTE);
        }
    }
}
