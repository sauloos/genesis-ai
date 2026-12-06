package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.agent.config.AgentProperties;
import ai.genesisbrands.fulfilment.BookSpineDesignRecord;
import ai.genesisbrands.fulfilment.BookSpineDesignRecordRepository;
import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.render.BrandTokenResolver;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.platform.print.SpineDesign;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.ClientBrand;
import ai.genesisbrands.service.GenericSingleShotAgentService;
import ai.genesisbrands.service.RetrievalService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Designs the spine of a book printed from a client's file (their brand book), the way the art
 * director briefs every other product: a designer agent looks at the front and back covers and the
 * logo versions, reads the brand kit, the brand foundation, Layer 1 best practice for books
 * ({@code assets/books.yaml}) and the Brain, and returns the spine as structured content
 * ({@link SpineDesign}). The cover file draws it at each book's own spine width.
 * <p>
 * One design per file: it is kept in {@link BookSpineDesignRecord} under the file's SHA-256, so every
 * photo, page and order of that file prints the same spine and a new file gets a new one. Config-only
 * agent key {@value #AGENT_KEY}; when the key is missing, the client has no brand or the call fails,
 * there is no design and the cover file derives the spine from the covers. Context is resolved
 * server-side from the asset's own client, never from a caller.
 */
@Service
public class BookSpineDesigner {

    public static final String AGENT_KEY = "book-spine-designer";
    static final String KIND = "BOOK-SPINE";

    private static final Logger log = LoggerFactory.getLogger(BookSpineDesigner.class);
    private static final float COVER_DPI = 48;
    private static final int MAX_MARK_BYTES = 4_000_000;
    private static final Set<String> NO_FOOT = Set.of("", "none", "null", "-");

    private final GenericSingleShotAgentService model;
    private final AgentProperties agentProperties;
    private final ProductArtDirector director;
    private final BrandTokenResolver brands;
    private final ObjectProvider<BookSpineDesignRecordRepository> records;
    private final ObjectProvider<RetrievalService> retrieval;
    private final ObjectMapper mapper;
    private BlobStorageService blobs;

    private final Map<String, Object> locks = new ConcurrentHashMap<>();
    private final Set<String> warming = ConcurrentHashMap.newKeySet();
    /** Files whose design failed this run, so a broken file is not sent to the model on every view. */
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final ExecutorService background = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "book-spine-designer");
        t.setDaemon(true);
        return t;
    });

    public BookSpineDesigner(GenericSingleShotAgentService model, AgentProperties agentProperties,
                             ProductArtDirector director, BrandTokenResolver brands,
                             ObjectProvider<BookSpineDesignRecordRepository> records,
                             ObjectProvider<RetrievalService> retrieval, ObjectMapper mapper) {
        this.model = model;
        this.agentProperties = agentProperties;
        this.director = director;
        this.brands = brands;
        this.records = records;
        this.retrieval = retrieval;
        this.mapper = mapper;
    }

    /** Optional: without it the spine carries no mark. */
    @Autowired(required = false)
    public void setBlobs(BlobStorageService blobs) {
        this.blobs = blobs;
    }

    public boolean enabled() {
        return agentProperties.has(AGENT_KEY);
    }

    /** The design kept for this file, without asking the agent; empty when there is none yet. */
    public Optional<SpineDesign> stored(ClientAsset asset, byte[] pdf) {
        if (asset == null || pdf == null) return Optional.empty();
        return record(asset, hash(pdf)).flatMap(r -> toDesign(asset, r.getDesignJson()));
    }

    /** The design for this file, asking the agent (and waiting) when there is none yet. */
    public Optional<SpineDesign> design(ClientAsset asset, byte[] pdf) {
        if (asset == null || pdf == null || !enabled()) return stored(asset, pdf);
        String hash = hash(pdf);
        Object lock = locks.computeIfAbsent(asset.getId(), k -> new Object());
        synchronized (lock) {
            Optional<BookSpineDesignRecord> known = record(asset, hash);
            if (known.isPresent()) return toDesign(asset, known.get().getDesignJson());
            if (failed.contains(hash)) return Optional.empty();
            Optional<String> json = ask(asset, pdf);
            if (json.isEmpty()) {
                failed.add(hash);
                return Optional.empty();
            }
            save(asset, hash, json.get());
            return toDesign(asset, json.get());
        }
    }

    /** Starts a design in the background when the file has none yet; returns at once. */
    public void warm(ClientAsset asset, byte[] pdf) {
        if (asset == null || pdf == null || !enabled()) return;
        String hash = hash(pdf);
        if (failed.contains(hash) || record(asset, hash).isPresent() || !warming.add(hash)) return;
        background.execute(() -> {
            try {
                design(asset, pdf);
            } catch (RuntimeException e) {
                log.warn("Spine design for asset {} failed: {}", asset.getId(), e.getMessage());
            } finally {
                warming.remove(hash);
            }
        });
    }

    // ---- the agent ------------------------------------------------------------------------

    Optional<String> ask(ClientAsset asset, byte[] pdf) {
        Optional<ClientBrand> brand = brands.brand(asset.getClientRef());
        Optional<BrandTokens> tokens = brands.forClient(asset.getClientRef());
        if (brand.isEmpty() || tokens.isEmpty()) return Optional.empty();
        BrandTokens t = tokens.get();
        Covers covers = covers(pdf);

        StringBuilder in = new StringBuilder(8000);
        in.append("# Book\n").append(asset.getLabel() == null ? "Brand book" : asset.getLabel())
            .append(", printed from the client's file. The same spine is set on every book made from it: hardcover")
            .append(" spines from about 6 mm, softcovers wider.\n");
        if (covers.front != null) {
            in.append("Front cover's colour at the spine edge: ").append(covers.frontEdge).append('\n');
            if (covers.backEdge != null) in.append("Back cover's colour at the spine edge: ").append(covers.backEdge).append('\n');
            in.append("The front cover").append(covers.back != null ? " and the back cover are" : " is")
                .append(" attached first, in that order.\n");
        }
        in.append("\n# Brand kit\nName: ").append(BrandTokens.displayName(t.name())).append('\n');
        in.append("Colours: primary ").append(t.primary()).append(", secondary ").append(t.secondary())
            .append(", accent ").append(t.accent()).append(", neutral ").append(t.neutral())
            .append(", paper ").append(t.paper()).append('\n');
        in.append("Fonts: heading ").append(t.headingFont()).append(", body ").append(t.bodyFont()).append('\n');
        List<byte[]> logos = director.logoImages(brand.get());
        in.append(logoLines(brand.get(), !logos.isEmpty())).append('\n');

        List<String> sources = new ArrayList<>();
        String foundation = director.foundation(asset.getClientRef());
        if (foundation != null) {
            in.append("\n# Brand foundation (brand book and playbook)\n").append(ProductArtDirector.clip(foundation, 3000)).append('\n');
            sources.add("foundation");
        }
        String practice = director.bestPractice(KIND);
        if (!practice.isBlank()) in.append("\n# Best practice for book spines (Layer 1)\n").append(practice).append('\n');
        List<RetrievalService.KnowledgeHit> hits = knowledge(foundation);
        if (!hits.isEmpty()) {
            in.append("\n# Related knowledge (agency method and past work)\n");
            hits.forEach(h -> in.append("- [").append(h.layer()).append("] ").append(ProductArtDirector.clip(h.text(), 700)).append('\n'));
        }
        in.append("\n").append(OUTPUT);

        List<byte[]> images = new ArrayList<>();
        if (covers.front != null) images.add(covers.front);
        if (covers.back != null) images.add(covers.back);
        images.addAll(logos);
        try {
            String reply = images.isEmpty() ? model.generate(AGENT_KEY, in.toString(), asset.getClientRef())
                : model.generate(AGENT_KEY, in.toString(), asset.getClientRef(), images);
            Map<String, Object> m = parse(reply);
            if (m == null) {
                log.warn("Spine designer reply was not JSON for asset {}", asset.getId());
                return Optional.empty();
            }
            Map<String, Object> checked = check(m, brand.get(), t, covers);
            log.info("Spine designed for asset {} ({}): {}", asset.getId(), String.join(", ", sources), checked.get("rationale"));
            return Optional.of(mapper.writeValueAsString(checked));
        } catch (Exception e) {
            log.warn("Spine designer failed for asset {}: {}", asset.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    static final String OUTPUT = """
        # Output
        Reply with ONE JSON object and nothing else:
        {
          "background": "#rrggbb, the spine's colour",
          "ink": "#rrggbb, the text colour",
          "accent": "#rrggbb, the colour of the rules",
          "upper": true or false (title in capitals),
          "tracking": letter spacing for the title in ems, 0 to 0.3,
          "titleFont": "heading" or "body",
          "logoVersion": one of the logo versions listed under Brand kit, or "" for no mark,
          "colourway": one of that version's colour ways,
          "foot": "a few words for the foot of the spine, or empty",
          "rules": true or false (hairlines between the mark, the title and the foot),
          "rationale": "why, in two sentences, naming the best practice you followed"
        }
        The title is always the brand's name exactly as given; you choose how it is set, not its words.
        """;

    /** The agent's choices, held to what the brand has: real colours, a real logo version, the brand's name and fonts. */
    Map<String, Object> check(Map<String, Object> m, ClientBrand brand, BrandTokens t, Covers covers) {
        Map<String, Object> out = new LinkedHashMap<>();
        String fallbackBg = covers.frontEdge != null ? covers.frontEdge : t.primary();
        String bg = hex(str(m, "background"), fallbackBg);
        out.put("background", bg);
        out.put("ink", hex(str(m, "ink"), "#ffffff"));
        out.put("accent", hex(str(m, "accent"), (String) out.get("ink")));
        out.put("title", BrandTokens.displayName(t.name()));
        out.put("titleFamily", "body".equalsIgnoreCase(str(m, "titleFont")) ? t.bodyFont() : t.headingFont());
        out.put("upper", Boolean.TRUE.equals(m.get("upper")) || "true".equalsIgnoreCase(str(m, "upper")));
        double tracking;
        try {
            tracking = Double.parseDouble(String.valueOf(m.getOrDefault("tracking", "0.08")));
        } catch (NumberFormatException e) {
            tracking = 0.08;
        }
        out.put("tracking", Math.max(0, Math.min(0.3, tracking)));
        String version = ProductArtDirector.known(brand, str(m, "logoVersion"));
        if (version != null) {
            out.put("logoVersion", version);
            out.put("colourway", ProductArtDirector.colourwayOf(brand, version, str(m, "colourway")));
        }
        String foot = str(m, "foot");
        if (foot != null && !NO_FOOT.contains(foot.toLowerCase(Locale.ROOT))) {
            out.put("foot", foot.length() > 40 ? foot.substring(0, 40).trim() : foot);
            out.put("footFamily", t.bodyFont());
        }
        out.put("rules", Boolean.TRUE.equals(m.get("rules")) || "true".equalsIgnoreCase(str(m, "rules")));
        String why = str(m, "rationale");
        if (why != null) out.put("rationale", ProductArtDirector.clip(why, 600));
        return out;
    }

    /** The stored JSON as the SDK shape, with the mark's image read from the brand kit. */
    Optional<SpineDesign> toDesign(ClientAsset asset, String json) {
        try {
            Map<String, Object> m = mapper.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {});
            byte[] mark = null;
            String version = str(m, "logoVersion");
            if (version != null) mark = mark(asset.getClientRef(), version, str(m, "colourway"));
            double tracking = m.get("tracking") instanceof Number n ? n.doubleValue() : 0;
            return Optional.of(new SpineDesign(str(m, "background"), str(m, "ink"), str(m, "accent"), str(m, "title"),
                str(m, "titleFamily"), Boolean.TRUE.equals(m.get("upper")), tracking, mark, str(m, "foot"),
                str(m, "footFamily"), Boolean.TRUE.equals(m.get("rules"))));
        } catch (Exception e) {
            log.warn("Stored spine design of asset {} is unreadable: {}", asset.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    private final Map<String, byte[]> marks = java.util.Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > 24;
        }
    });

    private byte[] mark(String clientRef, String version, String colourway) {
        if (blobs == null) return null;
        ClientBrand brand = brands.brand(clientRef).orElse(null);
        ClientBrand.LogoVersion v = brand == null ? null : brand.logo(version);
        if (v == null || v.files().isEmpty()) return null;
        String url = colourway == null ? null : v.files().get(colourway);
        if (url == null) url = v.files().values().iterator().next();
        if (!url.startsWith("/api/assets/") || url.contains("..")) return null;
        byte[] known = marks.get(url);
        if (known != null) return known;
        try {
            byte[] png = blobs.download(url.substring("/api/assets/".length()));
            if (png == null || png.length == 0 || png.length > MAX_MARK_BYTES) return null;
            marks.put(url, png);
            return png;
        } catch (Exception e) {
            log.debug("Spine mark {} unreadable: {}", url, e.getMessage());
            return null;
        }
    }

    // ---- inputs ---------------------------------------------------------------------------

    /** The front and back covers as small PNGs, and their colours along the spine edge. */
    record Covers(byte[] front, byte[] back, String frontEdge, String backEdge) {}

    static Covers covers(byte[] pdf) {
        try (PDDocument doc = PDDocument.load(pdf)) {
            int n = doc.getNumberOfPages();
            if (n == 0) return new Covers(null, null, null, null);
            PDFRenderer r = new PDFRenderer(doc);
            BufferedImage front = r.renderImageWithDPI(0, COVER_DPI, ImageType.RGB);
            BufferedImage back = n > 1 ? r.renderImageWithDPI(n - 1, COVER_DPI, ImageType.RGB) : null;
            return new Covers(png(front), back == null ? null : png(back), edge(front, true),
                back == null ? null : edge(back, false));
        } catch (Exception e) {
            return new Covers(null, null, null, null);
        }
    }

    /** The median colour of the column of pixels along the spine side (the left of the front, the right of the back). */
    static String edge(BufferedImage img, boolean left) {
        int w = img.getWidth(), h = img.getHeight();
        int band = Math.max(1, w / 60);
        int[] r = new int[h * band], g = new int[r.length], b = new int[r.length];
        int k = 0;
        for (int y = 0; y < h; y++) {
            for (int i = 0; i < band; i++) {
                int rgb = img.getRGB(left ? i : w - 1 - i, y);
                r[k] = (rgb >> 16) & 255;
                g[k] = (rgb >> 8) & 255;
                b[k++] = rgb & 255;
            }
        }
        Arrays.sort(r);
        Arrays.sort(g);
        Arrays.sort(b);
        return String.format(Locale.ROOT, "#%02x%02x%02x", r[k / 2], g[k / 2], b[k / 2]);
    }

    private static byte[] png(BufferedImage img) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static String logoLines(ClientBrand b, boolean imagesAttached) {
        if (b.logos().isEmpty()) return "Logo versions: none (leave logoVersion empty)";
        StringBuilder s = new StringBuilder("Logo versions (version: colour ways; what it shows)"
            + (imagesAttached ? ". Their full-colour images are attached after the covers, in this order" : "") + ":\n");
        ClientBrand.LogoVersion primary = b.primaryLogo();
        for (ClientBrand.LogoVersion v : b.logos()) {
            s.append("- ").append(v.key()).append(v == primary ? " (primary)" : "").append(": ")
                .append(String.join(", ", v.files().keySet()));
            if (v.description() != null && !v.description().isBlank()) s.append("; ").append(v.description());
            s.append('\n');
        }
        return s.toString().stripTrailing();
    }

    private List<RetrievalService.KnowledgeHit> knowledge(String foundation) {
        RetrievalService r = retrieval.getIfAvailable();
        if (r == null) return List.of();
        try {
            return r.search("book spine and cover design for a brand book. "
                + (foundation == null ? "" : ProductArtDirector.clip(foundation, 300)), 4, List.of("layer1", "layer2"));
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    // ---- storage --------------------------------------------------------------------------

    private Optional<BookSpineDesignRecord> record(ClientAsset asset, String hash) {
        BookSpineDesignRecordRepository repo = records.getIfAvailable();
        if (repo == null) return Optional.empty();
        try {
            return repo.findById(asset.getId())
                .filter(r -> hash.equals(r.getSourceHash()) && asset.getClientRef().equals(r.getClientRef()));
        } catch (RuntimeException e) {
            log.warn("Could not read the spine design of asset {}: {}", asset.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    private void save(ClientAsset asset, String hash, String json) {
        BookSpineDesignRecordRepository repo = records.getIfAvailable();
        if (repo == null) return;
        try {
            BookSpineDesignRecord r = repo.findById(asset.getId()).orElseGet(BookSpineDesignRecord::new);
            r.setAssetId(asset.getId());
            r.setClientRef(asset.getClientRef());
            r.setSourceHash(hash);
            r.setDesignJson(json);
            repo.save(r);
        } catch (RuntimeException e) {
            log.warn("Could not keep the spine design of asset {}: {}", asset.getId(), e.getMessage());
        }
    }

    static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- helpers --------------------------------------------------------------------------

    private Map<String, Object> parse(String reply) {
        if (reply == null) return null;
        int a = reply.indexOf('{');
        int b = reply.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            return mapper.readValue(reply.substring(a, b + 1).replaceAll(",(\\s*[}\\]])", "$1"),
                new TypeReference<LinkedHashMap<String, Object>>() {});
        } catch (Exception e) {
            return null;
        }
    }

    static String hex(String v, String fallback) {
        return v != null && v.trim().matches("#[0-9a-fA-F]{6}") ? v.trim().toLowerCase(Locale.ROOT) : fallback;
    }

    private static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null) return null;
        String s = v.toString().trim();
        return s.isEmpty() ? null : s;
    }
}
