package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.agent.config.AgentProperties;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.Decoration;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.ClientOwnSubjectResolver;
import ai.genesisbrands.service.ConsultantSubject;
import ai.genesisbrands.service.ConsultantSubjectProvider;
import ai.genesisbrands.service.GenericSingleShotAgentService;
import ai.genesisbrands.service.Layer1Service;
import ai.genesisbrands.service.RetrievalService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The orchestrator step of every product design: before the asset agent writes a word, the art
 * director reads what the Brain knows and writes an art brief. It draws on
 * <ul>
 *   <li>the client's brand foundation (playbook, audience, industry) through the core subject SPIs,</li>
 *   <li>the brand kit (palette, fonts, every logo version and colour way),</li>
 *   <li>Layer 1 best practice for this asset type ({@code assets/*.yaml}, matched by their
 *       {@code kinds:} line, plus {@code assets/general.yaml}),</li>
 *   <li>accepted training sessions tagged with this asset type or agent,</li>
 *   <li>the closest Layer 1 and Layer 2 passages (agency method and past engagements),</li>
 * </ul>
 * and the request itself (origin, the client's words, a pinned logo version). The brief chooses the
 * logo version and colour way, the composition and the words' job; the asset agent then executes it.
 * <p>
 * Config-only agent key {@value #AGENT_KEY} ({@code agents/product-art-director/agent.yml}); when
 * the key is missing or the call fails, design continues without a brief. Context is resolved
 * server-side from the client reference, never from the caller.
 */
@Service
public class ProductArtDirector {

    public static final String AGENT_KEY = "product-art-director";

    private static final Logger log = LoggerFactory.getLogger(ProductArtDirector.class);
    private static final Pattern KINDS_LINE = Pattern.compile("(?m)^kinds:\\s*\\[([^\\]]*)]");
    private static final int MAX_FOUNDATION = 6000;
    private static final int MAX_MODULE = 6000;

    private final GenericSingleShotAgentService model;
    private final AgentProperties agentProperties;
    private final ObjectProvider<Layer1Service> layer1;
    private final ObjectProvider<RetrievalService> retrieval;
    private final ObjectProvider<ClientUserRepository> clientUsers;
    private final ObjectProvider<ClientOwnSubjectResolver> subjectResolver;
    private final ObjectProvider<ConsultantSubjectProvider> subjects;
    private final ObjectMapper mapper;

    public ProductArtDirector(GenericSingleShotAgentService model, AgentProperties agentProperties,
                              ObjectProvider<Layer1Service> layer1, ObjectProvider<RetrievalService> retrieval,
                              ObjectProvider<ClientUserRepository> clientUsers,
                              ObjectProvider<ClientOwnSubjectResolver> subjectResolver,
                              ObjectProvider<ConsultantSubjectProvider> subjects, ObjectMapper mapper) {
        this.model = model;
        this.agentProperties = agentProperties;
        this.layer1 = layer1;
        this.retrieval = retrieval;
        this.clientUsers = clientUsers;
        this.subjectResolver = subjectResolver;
        this.subjects = subjects;
        this.mapper = mapper;
    }

    /**
     * The art brief.
     *
     * @param text        the brief as prompt text for the asset agent (empty when none)
     * @param logoVersion the logo version to place, or null for the primary logo
     * @param colourway   the colour way of that version, or null for full colour
     * @param bestPractice the Layer 1 best practice for this type, for the reviewer
     * @param sources     where the brief drew from, for the client and the logs
     */
    public record ArtBrief(String text, String logoVersion, String colourway, String bestPractice,
                           List<String> sources, Map<String, Object> raw) {
        public static final ArtBrief NONE = new ArtBrief("", null, null, "", List.of(), Map.of());

        public ArtBrief withColourway(String way) {
            return new ArtBrief(text, logoVersion, way, bestPractice, sources, raw);
        }

        public boolean isEmpty() {
            return text == null || text.isBlank();
        }
    }

    /** What the director is asked about. */
    public record Ask(String kind, String label, String agentId, PrintSpec spec, String layout, BrandTokens brand,
                      ClientBrand clientBrand, String clientRef, ArtDirection direction, String hints, String feedback,
                      Decoration decoration, String current) {
        public Ask {
            if (decoration == null) decoration = Decoration.PRINT;
        }

        /** {@code current} is the design being revised (its content as JSON), or null for a new design. */
        public Ask(String kind, String label, String agentId, PrintSpec spec, String layout, BrandTokens brand,
                   ClientBrand clientBrand, String clientRef, ArtDirection direction, String hints, String feedback,
                   Decoration decoration) {
            this(kind, label, agentId, spec, layout, brand, clientBrand, clientRef, direction, hints, feedback, decoration, null);
        }

        public Ask(String kind, String label, String agentId, PrintSpec spec, String layout, BrandTokens brand,
                   ClientBrand clientBrand, String clientRef, ArtDirection direction, String hints, String feedback) {
            this(kind, label, agentId, spec, layout, brand, clientBrand, clientRef, direction, hints, feedback, Decoration.PRINT);
        }
    }

    /** Why the piece is made: the origin, the client's brief, the change asked and, for a revision, the current design. */
    static String request(Ask ask) {
        StringBuilder in = new StringBuilder();
        in.append("\n# Why this is being made\n").append(ask.direction().describe()).append('\n');
        if (ask.hints() != null && !ask.hints().isBlank()) in.append("The client wrote: \"").append(ask.hints().trim()).append("\"\n");
        if (ask.feedback() != null && !ask.feedback().isBlank()) in.append("Change asked: \"").append(ask.feedback().trim()).append("\"\n");
        if (ask.current() != null && !ask.current().isBlank()) {
            in.append("\n# The current design (this is a revision)\n").append(clip(ask.current(), 6000)).append('\n')
                .append("Direct a revision of THIS design: keep its product name, details and words, and change only ")
                .append("what is asked. Never turn its real details into placeholders.\n");
        }
        return in.toString();
    }

    public boolean enabled() {
        return agentProperties.has(AGENT_KEY);
    }

    public ArtBrief direct(Ask ask) {
        String practice = bestPractice(ask.kind());
        if (!enabled()) return new ArtBrief("", pinned(ask).logoVersion(), pinned(ask).colourway(), practice, List.of(), Map.of());
        List<String> sources = new ArrayList<>();

        // Stable context (per client + per product kind): goes into the system message so it is
        // cached across the burst of product calls that share the same brand and product kind.
        // Brand kit, foundation, best practice and training change rarely within one kit-apply run.
        StringBuilder stable = new StringBuilder(6000);
        stable.append("# Brand kit\nName: ").append(ask.brand().name()).append('\n');
        if (!ask.brand().tagline().isEmpty()) stable.append("Tagline: ").append(ask.brand().tagline()).append('\n');
        stable.append("Colours: primary ").append(ask.brand().primary()).append(", secondary ").append(ask.brand().secondary())
            .append(", accent ").append(ask.brand().accent()).append(", neutral ").append(ask.brand().neutral())
            .append(", paper ").append(ask.brand().paper()).append('\n');
        stable.append("Fonts: ").append(ask.brand().headingFont()).append(" / ").append(ask.brand().bodyFont()).append('\n');
        stable.append(logoLine(ask)).append('\n');

        String foundation = foundation(ask.clientRef());
        if (foundation != null) {
            stable.append("\n# Brand foundation (brand book and playbook)\n").append(foundation).append('\n');
            sources.add("Brand foundation");
        }
        if (!practice.isBlank()) {
            stable.append("\n# Best practice for this product (Layer 1)\n").append(practice).append('\n');
            sources.add("Best practice: " + ask.label());
        }
        List<String> training = training(ask);
        if (!training.isEmpty()) {
            stable.append("\n# What our trainers taught about this product\n");
            training.forEach(t -> stable.append("- ").append(clip(t, 1200)).append('\n'));
            sources.add("Training (" + training.size() + ")");
        }

        // Variable content (per request): the specific product and any RAG knowledge hits.
        StringBuilder in = new StringBuilder(3000);
        in.append("# Product\n").append(ask.label()).append(" (kind ").append(ask.kind()).append(", made by the ")
            .append(ask.agentId()).append(" agent on the ").append(ask.layout()).append(" layout)\n");
        in.append(sizeLine(ask.spec())).append('\n');
        if (!ask.decoration().designNote().isEmpty()) in.append(ask.decoration().designNote()).append('\n');
        if (ask.spec().faces().size() > 1) {
            in.append("Sides: ").append(String.join(", ", ask.spec().faces().stream().map(PrintSpec.Face::label).toList())).append('\n');
        }
        if (ask.spec().transparent()) in.append("Prints straight onto the product (no background panel).\n");
        in.append(request(ask));

        List<RetrievalService.KnowledgeHit> hits = knowledge(ask, foundation);
        if (!hits.isEmpty()) {
            in.append("\n# Related knowledge (agency method and past work)\n");
            for (RetrievalService.KnowledgeHit h : hits) {
                in.append("- [").append(h.layer()).append("] ").append(clip(h.text(), 900)).append('\n');
            }
            sources.add("Brain (" + hits.size() + " passages)");
        }
        in.append("\n").append(OUTPUT);
        List<byte[]> images = logoImages(ask.clientBrand());

        try {
            String reply = images.isEmpty()
                ? model.generateWithStableContext(AGENT_KEY, stable.toString(), in.toString(), ask.clientRef())
                : model.generateWithStableContext(AGENT_KEY, stable.toString(), in.toString(), ask.clientRef(), images);
            Map<String, Object> m = parse(reply);
            if (m == null) {
                log.warn("Art director reply was not JSON for {}", ask.kind());
                return new ArtBrief("", pinned(ask).logoVersion(), pinned(ask).colourway(), practice, sources, Map.of());
            }
            return brief(ask, m, practice, sources);
        } catch (RuntimeException e) {
            log.warn("Art director failed for {}: {}", ask.kind(), e.getMessage());
            return new ArtBrief("", pinned(ask).logoVersion(), pinned(ask).colourway(), practice, sources, Map.of());
        }
    }

    static final String OUTPUT = """
        # Output
        Reply with ONE JSON object and nothing else:
        {
          "concept": "the one idea of this piece, in a sentence",
          "logoVersion": one of the logo versions listed under Brand kit (or "" for the primary logo),
          "colourway": one of that version's colour ways,
          "composition": "where things go and how big, side by side for every side",
          "background": "paper", "primary", "secondary", "accent" or "neutral",
          "accent": a colour role for rules and highlights,
          "motif": "none", "dots", "stripes", "grid", "waves", "chevrons", "circles" or "corner",
          "words": "what the words must do and roughly how many, in the client's voice; quote the lines to use when you know them",
          "avoid": ["what would make this piece worse"],
          "rationale": "why, in two sentences, citing the best practice or knowledge you used"
        }
        A pinned logo version or colour way in the request cannot be changed.
        "The logo", "logo only" or "just the logo" means the PRIMARY version, as it is: never a symbol, a
        crop or the app icon in its place. Pick another version only for a reason you can name (a small
        or square space, a name already set nearby), and look at the attached images to see what each
        version really shows before you choose.
        What the client asked for comes first (for example "logo and tagline" means the logo and the tagline,
        not the name): where it meets a best-practice limit, find the form of it that works (fewer words,
        set larger, one line) rather than dropping or replacing it. Use the brand name exactly as given.
        """;

    ArtBrief brief(Ask ask, Map<String, Object> m, String practice, List<String> sources) {
        ArtDirection pin = pinned(ask);
        String version = pin.logoVersion() != null ? pin.logoVersion() : known(ask.clientBrand(), str(m, "logoVersion"));
        if (version == null) version = primaryKey(ask.clientBrand());
        String colourway = pin.colourway() != null ? pin.colourway() : colourwayOf(ask.clientBrand(), version, str(m, "colourway"));
        StringBuilder s = new StringBuilder("# Art direction (from the creative director; follow it)\n");
        line(s, "Concept", str(m, "concept"));
        if (version != null) line(s, "Logo", version + (colourway == null ? "" : ", " + colourway + " colour way") + " (already placed by the layout)");
        line(s, "Composition", str(m, "composition"));
        line(s, "Background", str(m, "background"));
        line(s, "Accent", str(m, "accent"));
        line(s, "Motif", str(m, "motif"));
        line(s, "Words", str(m, "words"));
        if (m.get("avoid") instanceof List<?> l && !l.isEmpty()) {
            s.append("Avoid:\n");
            l.forEach(o -> s.append("- ").append(o).append('\n'));
        }
        line(s, "Why", str(m, "rationale"));
        return new ArtBrief(s.append('\n').toString(), version, colourway, practice, List.copyOf(sources), m);
    }

    private static ArtDirection pinned(Ask ask) {
        ArtDirection d = ask.direction();
        if (d.logoVersion() == null || ask.clientBrand() == null || ask.clientBrand().logo(d.logoVersion()) == null) {
            return new ArtDirection(d.origin(), null, null);
        }
        return d;
    }

    /** A logo version the brand really has, else null (the primary logo). */
    static String known(ClientBrand brand, String version) {
        if (brand == null || version == null || version.isBlank()) return null;
        ClientBrand.LogoVersion v = brand.logo(version.trim());
        return v == null ? null : v.key();
    }

    /** The brand's primary logo version, so "the logo" places what the client approved as primary. */
    static String primaryKey(ClientBrand brand) {
        ClientBrand.LogoVersion v = brand == null ? null : brand.primaryLogo();
        return v == null ? null : v.key();
    }

    static String colourwayOf(ClientBrand brand, String version, String colourway) {
        if (brand == null || version == null) return null;
        ClientBrand.LogoVersion v = brand.logo(version);
        if (v == null || v.files().isEmpty()) return null;
        if (colourway != null) {
            String c = colourway.trim().toLowerCase(Locale.ROOT);
            if (v.files().containsKey(c)) return c;
        }
        return v.files().keySet().iterator().next();
    }

    private String logoLine(Ask ask) {
        ClientBrand b = ask.clientBrand();
        if (b == null || b.logos().isEmpty()) {
            return "Logo: " + (ask.brand().hasLogo() ? "one primary logo" : "none yet (the name is set as a wordmark)");
        }
        StringBuilder s = new StringBuilder("Logo versions (version: colour ways; what it shows). "
            + "Their full-colour images are attached in this order:\n");
        ClientBrand.LogoVersion primary = b.primaryLogo();
        for (ClientBrand.LogoVersion v : b.logos()) {
            s.append("- ").append(v.key()).append(v == primary ? " (PRIMARY: \"the logo\")" : "").append(": ")
                .append(String.join(", ", v.files().keySet()));
            if (v.description() != null && !v.description().isBlank()) s.append("; ").append(v.description());
            s.append('\n');
        }
        if (ask.direction().logoVersion() != null) {
            s.append("Pinned by the client: ").append(ask.direction().logoVersion())
                .append(ask.direction().colourway() == null ? "" : ", " + ask.direction().colourway()).append('\n');
        }
        return s.toString().stripTrailing();
    }

    private static final int MAX_LOGO_IMAGES = 6;
    private static final int MAX_LOGO_IMAGE_BYTES = 3_000_000;

    private BlobStorageService blobs;

    /** Optional: without it the director reads the versions' descriptions but not their images. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setBlobs(BlobStorageService blobs) {
        this.blobs = blobs;
    }

    /** Each listed version's full-colour PNG, in the listed order; a version that cannot be read is left out. */
    List<byte[]> logoImages(ClientBrand b) {
        if (blobs == null || b == null || b.logos().isEmpty()) return List.of();
        List<byte[]> out = new ArrayList<>();
        for (ClientBrand.LogoVersion v : b.logos()) {
            if (out.size() >= MAX_LOGO_IMAGES) break;
            String url = v.files().getOrDefault("full", v.files().isEmpty() ? null : v.files().values().iterator().next());
            if (url == null || !url.startsWith("/api/assets/") || url.contains("..")) continue;
            try {
                byte[] png = blobs.download(url.substring("/api/assets/".length()));
                if (png != null && png.length > 0 && png.length <= MAX_LOGO_IMAGE_BYTES) out.add(png);
            } catch (Exception e) {
                log.debug("Art director: logo image {} unreadable: {}", url, e.getMessage());
            }
        }
        // Mismatched order would mislabel the images; send them only when every version came through.
        return out.size() == Math.min(b.logos().size(), MAX_LOGO_IMAGES) ? out : List.of();
    }

    // ---- Brain -----------------------------------------------------------------------------

    /**
     * The Layer 1 best practice for a kind: {@code assets/general.yaml} plus every
     * {@code assets/*.yaml} whose {@code kinds:} line names it. Kinds compare without case and
     * with {@code _} and {@code -} as one ({@code BUSINESS_CARD} = {@code business-card}).
     */
    public String bestPractice(String kind) {
        Layer1Service l1 = layer1.getIfAvailable();
        if (l1 == null || kind == null) return "";
        String want = norm(kind);
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, String> e : l1.listModules().entrySet()) {
            if (!e.getKey().startsWith("assets/") && !e.getKey().startsWith("assets\\")) continue;
            Set<String> kinds = kindsOf(e.getValue());
            if (kinds.contains("all") || kinds.contains(want)) {
                s.append(clip(e.getValue().strip(), MAX_MODULE)).append("\n\n");
            }
        }
        return s.toString().strip();
    }

    static Set<String> kindsOf(String module) {
        Matcher m = KINDS_LINE.matcher(module);
        Set<String> out = new LinkedHashSet<>();
        if (!m.find()) return out;
        for (String k : m.group(1).split(",")) {
            String n = norm(k.replace("\"", "").replace("'", ""));
            if (!n.isEmpty()) out.add(n);
        }
        return out;
    }

    static String norm(String kind) {
        return kind.trim().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private List<String> training(Ask ask) {
        RetrievalService r = retrieval.getIfAvailable();
        if (r == null) return List.of();
        Set<String> tags = new LinkedHashSet<>();
        tags.add(ask.kind());
        tags.add(ask.kind().toUpperCase(Locale.ROOT).replace('-', '_'));
        tags.add(norm(ask.kind()));
        if (ask.agentId() != null) tags.add(ask.agentId());
        try {
            return r.retrieveTraining(ask.label() + " design best practice", List.copyOf(tags), 4);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private List<RetrievalService.KnowledgeHit> knowledge(Ask ask, String foundation) {
        RetrievalService r = retrieval.getIfAvailable();
        if (r == null) return List.of();
        String industry = foundation == null ? "" : clip(foundation, 300);
        try {
            return r.search(ask.label() + " branded product design: what works. " + industry, 5, List.of("layer1", "layer2"));
        } catch (RuntimeException e) {
            log.debug("Knowledge search unavailable: {}", e.getMessage());
            return List.of();
        }
    }

    /** The client's own subject (playbook, audience, industry), or null. */
    String foundation(String clientRef) {
        if (clientRef == null || clientRef.isBlank()) return null;
        ClientOwnSubjectResolver resolver = subjectResolver.getIfAvailable();
        ConsultantSubjectProvider provider = subjects.getIfAvailable();
        ClientUserRepository users = clientUsers.getIfAvailable();
        if (resolver == null || provider == null || users == null) return null;
        try {
            Optional<String> id = users.findById(clientRef).flatMap(resolver::resolveOwnSubjectId);
            if (id.isEmpty()) return null;
            ConsultantSubject s = provider.find(id.get());
            if (s == null) return null;
            StringBuilder sb = new StringBuilder();
            line(sb, "Industry", s.industry());
            line(sb, "Audience", s.audience());
            if (s.brief() != null && !s.brief().isBlank()) sb.append(clip(s.brief().trim(), MAX_FOUNDATION)).append('\n');
            return sb.isEmpty() ? null : sb.toString();
        } catch (RuntimeException e) {
            log.warn("Could not load the brand foundation for the art director: {}", e.getMessage());
            return null;
        }
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static String sizeLine(PrintSpec spec) {
        String unit = spec.unit().name().toLowerCase(Locale.ROOT);
        return "Size: " + fmt(spec.trimW()) + " × " + fmt(spec.trimH()) + " " + unit
            + (spec.digital() ? ", screen" : ", print");
    }

    private Map<String, Object> parse(String reply) {
        if (reply == null) return null;
        int a = reply.indexOf('{');
        int b = reply.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            return mapper.readValue(reply.substring(a, b + 1).replaceAll(",(\\s*[}\\]])", "$1"), new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return null;
        }
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        return v == null ? null : v.toString().trim();
    }

    private static void line(StringBuilder s, String label, String value) {
        if (value != null && !value.isBlank()) s.append(label).append(": ").append(value.trim()).append('\n');
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.2f", v);
    }

    static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
