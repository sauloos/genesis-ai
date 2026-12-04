package ai.genesisbrands.controller;

import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.security.ClientAuthHelper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

/** The brandName widget's backend: the signed-in client's name forms, and choosing what they do in words. */
@RestController
@RequestMapping("/api/client/brand-name")
@RequiredArgsConstructor
public class BrandNameController {

    /** Longest descriptor that still sits under a logo. */
    static final int MAX_DESCRIPTOR = 40;

    private final BrandNameSource source;
    private final ClientAuthHelper clientAuthHelper;

    public record ChooseRequest(String descriptor) {}

    public record ChooseResponse(String jobId, String descriptor) {}

    @GetMapping
    public BrandNameSource.Names names(HttpServletRequest req) {
        return source.namesFor(client(req).getId())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No finished brand yet"));
    }

    @PostMapping("/descriptor")
    public ChooseResponse choose(@RequestBody ChooseRequest body, HttpServletRequest req) {
        String clientUserId = client(req).getId();
        String descriptor = tidy(body == null ? null : body.descriptor());
        if (descriptor == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Use two to four plain words, up to " + MAX_DESCRIPTOR + " characters");
        }
        if (source.namesFor(clientUserId).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No finished brand yet");
        }
        return new ChooseResponse(source.chooseDescriptor(clientUserId, descriptor), descriptor);
    }

    /** Collapses spaces, drops quotes and a trailing full stop; null when empty, too long or not words. */
    static String tidy(String raw) {
        if (raw == null) return null;
        String s = raw.replaceAll("[\\s\\u00a0]+", " ").strip()
            .replaceAll("^[\"'“‘]+|[\"'”’]+$", "").strip();
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1).strip();
        if (s.isEmpty() || s.length() > MAX_DESCRIPTOR || "null".equals(s.toLowerCase(Locale.ROOT))) return null;
        if (s.chars().noneMatch(Character::isLetter) || s.contains("<") || s.contains(">")) return null;
        return s;
    }

    private ClientUser client(HttpServletRequest req) {
        return clientAuthHelper.resolve(req).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }
}
