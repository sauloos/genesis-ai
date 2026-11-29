package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.service.BlobStorageService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Product mockups for a template: each entry of {@code mockupsJson}
 * ({@code {key, imageKey, printArea: {x, y, w, h}, transform: {fit, rotate, opacity, blend}}})
 * names a base photo in blob storage, and the design's preview PNG is composited onto its print
 * area by {@link MockupCompositor}. A mockup whose photo is missing is skipped, not fatal.
 */
@Service
public class MockupService {

    private static final Logger log = LoggerFactory.getLogger(MockupService.class);

    private final BlobStorageService blobs;
    private final ObjectMapper mapper;

    public MockupService(BlobStorageService blobs, ObjectMapper mapper) {
        this.blobs = blobs;
        this.mapper = mapper;
    }

    /** One composited mockup image. */
    public record Mockup(String key, byte[] png) {}

    @SuppressWarnings("unchecked")
    public List<Mockup> mockups(PrintTemplate template, byte[] designPng) {
        List<Mockup> out = new ArrayList<>();
        if (template == null || template.getMockupsJson() == null || template.getMockupsJson().isBlank() || designPng == null) {
            return out;
        }
        List<Map<String, Object>> entries;
        try {
            entries = mapper.readValue(template.getMockupsJson(), new TypeReference<>() {});
        } catch (Exception e) {
            log.warn("Template {} has unreadable mockupsJson: {}", template.getId(), e.getMessage());
            return out;
        }
        for (Map<String, Object> m : entries) {
            String key = String.valueOf(m.getOrDefault("key", "mockup"));
            Object imageKey = m.get("imageKey");
            if (!(m.get("printArea") instanceof Map<?, ?> pa) || imageKey == null) continue;
            try {
                byte[] base = blobs.download(imageKey.toString());
                Map<String, Object> a = (Map<String, Object>) pa;
                MockupCompositor.Area area = new MockupCompositor.Area(num(a, "x"), num(a, "y"), num(a, "w"), num(a, "h"));
                MockupCompositor.Transform t = MockupCompositor.transform(
                    m.get("transform") instanceof Map<?, ?> tm ? (Map<String, Object>) tm : null);
                out.add(new Mockup(key, MockupCompositor.composite(base, designPng, area, t)));
            } catch (Exception e) {
                log.warn("Skipping mockup {} of template {}: {}", key, template.getId(), e.getMessage());
            }
        }
        return out;
    }

    private static double num(Map<String, Object> m, String k) {
        return m.get(k) instanceof Number n ? n.doubleValue() : 0;
    }
}
