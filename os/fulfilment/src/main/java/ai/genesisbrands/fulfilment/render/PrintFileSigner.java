package ai.genesisbrands.fulfilment.render;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Signs and verifies the expiring tokens in public print-file links, the same scheme as the
 * publishing runtime's signed media links ({@code TokenVault.sign/verify}: base64url
 * {@code expiry\npayload} plus an HMAC-SHA256 of it). The key is
 * {@code genesis.fulfilment.print-files.signing-key} (base64, 32 bytes), falling back to
 * {@code genesis.publishing.token-key}; with neither set, no links are issued.
 */
@Component
public class PrintFileSigner {

    private final SecretKeySpec key;

    public PrintFileSigner(@Value("${genesis.fulfilment.print-files.signing-key:${genesis.publishing.token-key:}}") String base64Key) {
        byte[] raw = decode(base64Key);
        this.key = raw == null ? null
            : new SecretKeySpec(sha256(("print-files:" + Base64.getEncoder().encodeToString(raw)).getBytes(StandardCharsets.UTF_8)), "HmacSHA256");
    }

    public boolean ready() {
        return key != null;
    }

    /** A URL-safe token carrying {@code payload} until {@code expires}. */
    public String sign(String payload, Instant expires) {
        if (!ready()) throw new IllegalStateException("No print-file signing key is set");
        String body = expires.getEpochSecond() + "\n" + payload;
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        return b64.encodeToString(body.getBytes(StandardCharsets.UTF_8)) + "." + b64.encodeToString(mac(body));
    }

    /** The payload of an intact, unexpired token. */
    public Optional<String> verify(String token, Instant now) {
        if (!ready() || token == null) return Optional.empty();
        int dot = token.indexOf('.');
        if (dot <= 0) return Optional.empty();
        try {
            Base64.Decoder b64 = Base64.getUrlDecoder();
            String body = new String(b64.decode(token.substring(0, dot)), StandardCharsets.UTF_8);
            if (!MessageDigest.isEqual(mac(body), b64.decode(token.substring(dot + 1)))) return Optional.empty();
            int nl = body.indexOf('\n');
            if (nl <= 0 || Long.parseLong(body.substring(0, nl)) < now.getEpochSecond()) return Optional.empty();
            return Optional.of(body.substring(nl + 1));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private byte[] mac(String body) {
        try {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(key);
            return m.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] decode(String k) {
        if (k == null || k.isBlank()) return null;
        try {
            byte[] raw = Base64.getDecoder().decode(k.trim());
            return raw.length == 32 ? raw : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
