package ai.genesisbrands.fulfilment.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Each asset agent's per-kind layout defaults, read from every {@code agents/<id>/asset-kinds.yml}
 * on the classpath (the agent module ships it next to its {@code agent.yml}): the kind's label,
 * layout family, default print spec and design hints. A {@code PrintTemplate} for the kind wins
 * over these; they are the fallback when no admin template exists yet (Playground, first runs).
 * <p>
 * File shape: {@code { agent: <id>, kinds: { <kind>: { label, layout, category, digital, hints,
 * spec: {trim: {w, h, unit}, bleed, safe, ...}, kit: {CATALOGUE_KIND: n} } } }}. {@code kit} says which digital
 * catalogue item (a kit's "Email signature", "Social media kit") is made of how many pieces of this kind.
 */
@Component
public class AssetKindCatalog {

    private static final Logger log = LoggerFactory.getLogger(AssetKindCatalog.class);
    static final String PATTERN = "classpath*:agents/*/asset-kinds.yml";

    /** One asset kind's defaults. {@code specJson} is a {@link PrintSpec} JSON string. */
    public record AssetKind(String id, String agentId, String label, String category, LayoutFamily family,
                            boolean digital, String specJson, String hints, Map<String, Integer> kit) {
        public AssetKind {
            kit = kit == null ? Map.of() : Map.copyOf(kit);
        }

        public AssetKind(String id, String agentId, String label, String category, LayoutFamily family,
                         boolean digital, String specJson, String hints) {
            this(id, agentId, label, category, family, digital, specJson, hints, Map.of());
        }
    }

    /** One piece of a digital catalogue item: the agent's kind and how many of it. */
    public record KitPiece(AssetKind kind, int count) {}

    private final Map<String, AssetKind> kinds;

    @org.springframework.beans.factory.annotation.Autowired
    public AssetKindCatalog(ObjectMapper mapper) {
        this(load(mapper));
    }

    AssetKindCatalog(Map<String, AssetKind> kinds) {
        this.kinds = Collections.unmodifiableMap(kinds);
    }

    public Optional<AssetKind> find(String kind) {
        return Optional.ofNullable(kind == null ? null : kinds.get(kind));
    }

    /**
     * The layout family for a template's kind. A catalogue product type (KEYCHAIN, MUG, TSHIRT) is
     * not one of the agent's design kinds, so it takes the family that every kind of the producing
     * agent shares (merch-graphics: all {@code mark}); without one it is a poster.
     */
    public LayoutFamily familyFor(String kind, String agentId) {
        Optional<AssetKind> k = find(kind);
        if (k.isPresent()) return k.get().family();
        List<AssetKind> own = agentId == null ? List.of() : forAgent(agentId);
        // A catalogue kind written in its own style (LETTERHEAD) names the agent's kind (letterhead).
        String id = kind == null ? null : kind.toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        for (AssetKind a : own) if (a.id().equals(id)) return a.family();
        List<LayoutFamily> families = own.stream().map(AssetKind::family).distinct().toList();
        return families.size() == 1 ? families.get(0) : LayoutFamily.POSTER;
    }

    public Collection<AssetKind> all() {
        return kinds.values();
    }

    /** The pieces an agent makes for a digital catalogue item (EMAIL_SIGNATURE, SOCIAL_KIT), in file order. */
    public List<KitPiece> kitPieces(String agentId, String catalogueKind) {
        if (agentId == null || catalogueKind == null) return List.of();
        return kinds.values().stream()
            .filter(k -> k.agentId().equals(agentId) && k.kit().getOrDefault(catalogueKind, 0) > 0)
            .map(k -> new KitPiece(k, k.kit().get(catalogueKind)))
            .toList();
    }

    public List<AssetKind> forAgent(String agentId) {
        return kinds.values().stream().filter(k -> k.agentId().equals(agentId)).toList();
    }

    @SuppressWarnings("unchecked")
    static Map<String, AssetKind> load(ObjectMapper mapper) {
        Map<String, AssetKind> out = new LinkedHashMap<>();
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources(PATTERN);
            for (Resource r : files) {
                try (InputStream in = r.getInputStream()) {
                    Object doc = new Yaml().load(in);
                    if (doc instanceof Map<?, ?> m) parse((Map<String, Object>) m, mapper, out);
                } catch (Exception e) {
                    log.warn("Skipping unreadable asset kinds file {}: {}", r, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Could not scan asset kinds: {}", e.getMessage());
        }
        return out;
    }

    private static Map<String, Integer> kit(Object raw) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (raw instanceof Map<?, ?> m) {
            m.forEach((k, v) -> {
                int n = v instanceof Number num ? num.intValue() : 1;
                if (k != null && n > 0) out.put(k.toString(), n);
            });
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static void parse(Map<String, Object> doc, ObjectMapper mapper, Map<String, AssetKind> out) throws Exception {
        String agent = String.valueOf(doc.get("agent"));
        if (!(doc.get("kinds") instanceof Map<?, ?> kinds)) return;
        for (Map.Entry<?, ?> e : kinds.entrySet()) {
            String id = String.valueOf(e.getKey());
            Map<String, Object> k = e.getValue() instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            Object spec = k.get("spec");
            if (spec == null) throw new IllegalArgumentException("Asset kind " + id + " has no spec");
            String specJson = mapper.writeValueAsString(spec);
            PrintSpec.parse(specJson, mapper); // fail loudly on a bad default
            LayoutFamily family = LayoutFamily.parse((String) k.get("layout"));
            out.put(id, new AssetKind(id, agent, String.valueOf(k.getOrDefault("label", id)),
                String.valueOf(k.getOrDefault("category", agent)), family == null ? LayoutFamily.POSTER : family,
                Boolean.TRUE.equals(k.get("digital")), specJson, k.get("hints") == null ? "" : k.get("hints").toString().trim(),
                kit(k.get("kit"))));
        }
    }
}
