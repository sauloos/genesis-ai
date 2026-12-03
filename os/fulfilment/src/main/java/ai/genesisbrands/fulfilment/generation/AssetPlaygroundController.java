package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.fulfilment.render.AssetKindCatalog;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.platform.CoreAgent;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

/**
 * The asset agents' shared Playground backend ({@code _shared/assetPlayground.js}). Admin only:
 * {@code /api/playground/**} is behind {@code AdminAgentApiFilter}. Generating for a client uses
 * that client's brand, loaded server-side; nothing is stored unless {@code store} is set.
 */
@RestController
@RequestMapping("/api/playground/assets")
public class AssetPlaygroundController {

    private final AssetGenerationService generation;
    private final AssetKindCatalog kinds;
    private final ClientUserRepository clients;

    public AssetPlaygroundController(AssetGenerationService generation, AssetKindCatalog kinds, ClientUserRepository clients) {
        this.generation = generation;
        this.kinds = kinds;
        this.clients = clients;
    }

    @GetMapping("/{agentId}/kinds")
    public List<Map<String, Object>> kinds(@PathVariable String agentId) {
        CoreAgent agent = agent(agentId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (String id : agent.producesAssetKinds()) {
            kinds.find(id).ifPresent(k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", k.id());
                m.put("label", k.label());
                m.put("category", k.category());
                m.put("layout", k.family().name().toLowerCase(Locale.ROOT));
                m.put("variants", k.family().variants());
                m.put("digital", k.digital());
                m.put("hints", k.hints());
                out.add(m);
            });
        }
        return out;
    }

    @GetMapping("/clients")
    public List<Map<String, String>> clients(@RequestParam(defaultValue = "") String q) {
        String needle = q.trim().toLowerCase(Locale.ROOT);
        List<Map<String, String>> out = new ArrayList<>();
        for (ClientUser u : clients.findAll(PageRequest.of(0, 1000, Sort.by(Sort.Direction.DESC, "createdAt")))) {
            String email = Objects.toString(u.getEmail(), "");
            String name = Objects.toString(u.getName(), "");
            if (!needle.isEmpty() && !email.toLowerCase(Locale.ROOT).contains(needle)
                && !name.toLowerCase(Locale.ROOT).contains(needle)) continue;
            out.add(Map.of("id", u.getId(), "email", email, "name", name));
            if (out.size() >= 50) break;
        }
        return out;
    }

    @GetMapping("/sample-brand")
    public Map<String, Object> sampleBrand() {
        return BrandTokens.sampleBrand().toMap();
    }

    public record GenerateBody(String kind, String templateId, String clientRef, String hints, String feedback,
                               Map<String, Object> previousContent, Boolean store, Boolean proof, Boolean includeHtml) {}

    @PostMapping("/{agentId}/generate")
    public Map<String, Object> generate(@PathVariable String agentId, @RequestBody GenerateBody body) {
        agent(agentId);
        AssetGenerationService.AssetResult r;
        try {
            r = generation.generate(new AssetGenerationService.AssetRequest(agentId, body.kind(), body.templateId(),
                blankToNull(body.clientRef()), body.hints(), body.feedback(), body.previousContent(),
                Boolean.TRUE.equals(body.store()), Boolean.TRUE.equals(body.proof()),
                ArtDirection.of(ArtDirection.PLAYGROUND)));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("assetId", r.assetId());
        out.put("kind", r.kind());
        out.put("label", r.label());
        out.put("content", r.content());
        out.put("previewPng", r.previewPng() == null ? null
            : "data:image/png;base64," + Base64.getEncoder().encodeToString(r.previewPng()));
        out.put("pdfBase64", r.pdf() == null ? null : Base64.getEncoder().encodeToString(r.pdf()));
        if (Boolean.TRUE.equals(body.includeHtml()) || r.previewPng() == null) out.put("html", r.html());
        out.put("evaluation", r.reviews());
        out.put("warnings", r.warnings());
        return out;
    }

    private CoreAgent agent(String agentId) {
        try {
            return generation.assetAgent(agentId);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
