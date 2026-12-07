package ai.genesisbrands.fulfilment.generation;

import ai.genesisbrands.agent.config.AgentProperties;
import ai.genesisbrands.fulfilment.ClientAsset;
import ai.genesisbrands.fulfilment.ClientAssetRepository;
import ai.genesisbrands.fulfilment.ClientAssetStore;
import ai.genesisbrands.fulfilment.PrintTemplate;
import ai.genesisbrands.fulfilment.PrintTemplateRepository;
import ai.genesisbrands.fulfilment.render.AssetKindCatalog;
import ai.genesisbrands.fulfilment.render.BrandTokenResolver;
import ai.genesisbrands.fulfilment.render.BrandTokens;
import ai.genesisbrands.fulfilment.render.Decoration;
import ai.genesisbrands.fulfilment.render.DefaultLayoutRenderer;
import ai.genesisbrands.fulfilment.render.EmbroideryLook;
import ai.genesisbrands.fulfilment.render.EngravingLook;
import ai.genesisbrands.fulfilment.render.FaceContent;
import ai.genesisbrands.fulfilment.render.LayoutComposer;
import ai.genesisbrands.fulfilment.render.LayoutContent;
import ai.genesisbrands.fulfilment.render.LayoutFamily;
import ai.genesisbrands.fulfilment.render.MockupCompositor;
import ai.genesisbrands.fulfilment.render.PrintSpec;
import ai.genesisbrands.platform.CoreAgent;
import ai.genesisbrands.platform.OutputMode;
import ai.genesisbrands.service.GenericSingleShotAgentService;
import ai.genesisbrands.service.Layer1Service;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Runs an asset agent (a CREATE agent that declares {@code producesAssetKinds()}): the model writes
 * the content JSON for a fixed layout's slots, an optional {@code <agentId>-evaluator} pass reviews
 * it, the layout engine renders it, and, for a client, the result is stored as a
 * {@link ClientAsset} through {@link ClientAssetStore}.
 * <p>
 * The model call is the generic runtime path ({@link GenericSingleShotAgentService}), so model,
 * prompt, token limit and RAG come from {@code agents/<id>/agent.yml} and admin overrides. The
 * evaluator runs when its config key exists and the agent's {@code max-iterations} is above 1;
 * admins set it to 1 to switch the review off. Brand context is resolved server-side from the
 * client reference, never taken from the caller.
 */
@Service
public class AssetGenerationService {

    private static final Logger log = LoggerFactory.getLogger(AssetGenerationService.class);

    private final GenericSingleShotAgentService model;
    private final AgentProperties agentProperties;
    private final ObjectProvider<CoreAgent> agents;
    private final AssetKindCatalog kinds;
    private final PrintTemplateRepository templates;
    private final DefaultLayoutRenderer renderer;
    private final BrandTokenResolver brands;
    private final ClientAssetStore store;
    private final ClientAssetRepository assets;
    private final ObjectProvider<Layer1Service> layer1;
    private final ObjectMapper mapper;
    private final String rubricModule;

    /** Tags new rows with the client's active workspace; absent in plain unit tests. */
    private ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setWorkspaceScope(ai.genesisbrands.fulfilment.WorkspaceScope workspaceScope) {
        this.workspaceScope = workspaceScope;
    }

    /** The orchestrator step; absent in plain unit tests, where design runs without a brief. */
    private ProductArtDirector director;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDirector(ProductArtDirector director) {
        this.director = director;
    }

    /** The client's account, for the person's name on a card or signature; absent in plain unit tests. */
    private ai.genesisbrands.repository.ClientUserRepository clientUsers;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setClientUsers(ai.genesisbrands.repository.ClientUserRepository clientUsers) {
        this.clientUsers = clientUsers;
    }

    /**
     * The person the piece is for, from the client's own account (server-side, per request): their
     * full name as registered, so a business card or email signature carries the surname too.
     * Empty when unknown; the playbook keeps first names only and never supplies this.
     */
    String personSection(String clientRef) {
        if (clientUsers == null || clientRef == null || clientRef.isBlank()) return "";
        String name;
        try {
            name = clientUsers.findById(clientRef).map(ai.genesisbrands.model.ClientUser::getName).orElse(null);
        } catch (RuntimeException e) {
            return "";
        }
        if (name == null || name.isBlank() || name.contains("@")) return "";
        return "# Person\nThe client's name: " + name.trim().replaceAll("\\s+", " ")
            + ". Where the piece names a person (a business card, an email signature), use exactly this name, "
            + "first name and surname. It is the only personal detail given: leave out any title, phone or email not given here.\n\n";
    }

    /** Word templates and header/footer pictures for the kinds that have them (the letterhead). */
    private ai.genesisbrands.fulfilment.render.OfficeFiles office;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setOffice(ai.genesisbrands.fulfilment.render.OfficeFiles office) {
        this.office = office;
    }

    /** Most revisions after looking at the rendered proof, whatever max-iterations says. */
    static final int MAX_PROOF_REVISIONS = 2;

    private String activeWorkspace(String clientRef) {
        return workspaceScope == null ? null : workspaceScope.activeId(clientRef);
    }

    public AssetGenerationService(GenericSingleShotAgentService model, AgentProperties agentProperties,
                                  ObjectProvider<CoreAgent> agents, AssetKindCatalog kinds,
                                  PrintTemplateRepository templates, DefaultLayoutRenderer renderer,
                                  BrandTokenResolver brands, ClientAssetStore store, ClientAssetRepository assets,
                                  ObjectProvider<Layer1Service> layer1, ObjectMapper mapper,
                                  @Value("${genesis.fulfilment.generation.rubric-module:}") String rubricModule) {
        this.model = model;
        this.agentProperties = agentProperties;
        this.agents = agents;
        this.kinds = kinds;
        this.templates = templates;
        this.renderer = renderer;
        this.brands = brands;
        this.store = store;
        this.assets = assets;
        this.layer1 = layer1;
        this.mapper = mapper;
        this.rubricModule = rubricModule;
    }

    /**
     * One generation.
     *
     * @param agentId         the asset agent
     * @param kind            one of the agent's asset kinds
     * @param templateId      a {@link PrintTemplate} for the kind, or null for the first active one
     *                        (else the kind's built-in default spec)
     * @param clientRef       the client whose brand to use and who owns the stored asset; null for
     *                        the sample brand
     * @param hints           free-text direction (event, offer, audience...)
     * @param feedback        what to change, when regenerating
     * @param previousContent the content being revised, when regenerating
     * @param store           true to save a {@link ClientAsset} (requires a clientRef)
     * @param proof           true to render a proof (marks, safe zone, watermark)
     */
    public record AssetRequest(String agentId, String kind, String templateId, String clientRef, String hints,
                               String feedback, Map<String, Object> previousContent, boolean store, boolean proof,
                               ArtDirection direction) {
        public AssetRequest {
            if (direction == null) direction = ArtDirection.SHOP_DEFAULT;
        }

        public AssetRequest(String agentId, String kind, String templateId, String clientRef, String hints,
                            String feedback, Map<String, Object> previousContent, boolean store, boolean proof) {
            this(agentId, kind, templateId, clientRef, hints, feedback, previousContent, store, proof, null);
        }
    }

    /** One evaluator round. */
    public record Review(int round, String verdict, String summary, List<String> issues) {}

    /** The result; {@code pdf}, {@code previewPng} and {@code printPng} are null when the app cannot rasterize. */
    public record AssetResult(String assetId, String agentId, String kind, String label, Map<String, Object> content,
                              String html, byte[] pdf, byte[] previewPng, byte[] printPng, List<Review> reviews,
                              List<String> warnings, List<String> leftOut, String changeMade) {

        /**
         * {@code leftOut}: details a requested change asked for that were left out because the
         * client has not given them; {@code changeMade}: "all", "some" or "none" of the change was
         * made, null when no change was asked or the designer did not say.
         */
        public AssetResult {
            leftOut = leftOut == null ? List.of() : List.copyOf(leftOut);
        }

        public AssetResult(String assetId, String agentId, String kind, String label, Map<String, Object> content,
                           String html, byte[] pdf, byte[] previewPng, byte[] printPng, List<Review> reviews,
                           List<String> warnings) {
            this(assetId, agentId, kind, label, content, html, pdf, previewPng, printPng, reviews, warnings, List.of(), null);
        }
    }

    public AssetResult generate(AssetRequest req) {
        CoreAgent agent = assetAgent(req.agentId());
        if (req.kind() == null || !agent.producesAssetKinds().contains(req.kind())) {
            throw new IllegalArgumentException("Agent " + agent.agentId() + " does not make " + req.kind());
        }
        PrintTemplate template = template(req.kind(), req.templateId());
        Optional<AssetKindCatalog.AssetKind> kindInfo = kinds.find(req.kind());
        return run(agent, template, kindInfo, kindInfo.map(AssetKindCatalog.AssetKind::label).orElse(req.kind()), req);
    }

    /**
     * Designs a client's product on a catalogue template: the template's own agent
     * ({@code producedBy}) writes the content for the template's own print spec, and the result is
     * stored as a print-ready {@link ClientAsset} of the template's kind. Catalogue kinds
     * ({@code TSHIRT}) need not be one of the agent's kinds ({@code apparel-front}); the agent's
     * design hints apply only when they are.
     *
     * @throws IllegalArgumentException when the template has no asset agent, or no print spec and no default for its kind
     */
    public AssetResult designForTemplate(PrintTemplate template, String clientRef, String hints, String feedback,
                                         Map<String, Object> previousContent) {
        return designForTemplate(template, clientRef, hints, feedback, previousContent, ArtDirection.SHOP_DEFAULT);
    }

    /** {@link #designForTemplate(PrintTemplate, String, String, String, Map)} with its origin and any pinned logo. */
    public AssetResult designForTemplate(PrintTemplate template, String clientRef, String hints, String feedback,
                                         Map<String, Object> previousContent, ArtDirection direction) {
        if (template.getProducedBy() == null || template.getProducedBy().isBlank()) {
            throw new IllegalArgumentException("Template " + template.getId() + " cannot be designed: it has no "
                + "producedBy (the asset agent that makes it)");
        }
        CoreAgent agent = assetAgent(template.getProducedBy());
        PrintTemplate effective = withDefaults(template);
        String kind = effective.getAssetKind() == null ? "product" : effective.getAssetKind();
        Optional<AssetKindCatalog.AssetKind> kindInfo = kinds.find(kind);
        if (kindInfo.isEmpty()) kindInfo = kinds.resolve(kind, agent.agentId(), template.getName());
        AssetRequest req = new AssetRequest(agent.agentId(), kind, template.getId(), clientRef, hints, feedback,
            previousContent, true, false, direction);
        return run(agent, effective, kindInfo, template.getName() == null ? kind : template.getName(), req);
    }

    private static boolean hasSpec(PrintTemplate t) {
        return t.getPrintSpecJson() != null && !t.getPrintSpecJson().isBlank();
    }

    /**
     * The template as it is designed: its own print spec, or, when it has none, the default spec
     * its agent declares for the template's kind in {@code asset-kinds.yml}. The result is a
     * transient copy; the stored template is never changed.
     *
     * @throws IllegalArgumentException naming the missing field when no default can be found
     */
    public PrintTemplate withDefaults(PrintTemplate t) {
        if (hasSpec(t)) return t;
        Optional<AssetKindCatalog.AssetKind> k = kinds.resolve(t.getAssetKind(), t.getProducedBy(), t.getName());
        if (k.isEmpty()) {
            String why = t.getAssetKind() == null || t.getAssetKind().isBlank()
                ? "it has no print spec and no kind, and agent " + t.getProducedBy()
                    + " has no single kind that matches its name; set the template's kind or print spec"
                : "it has no print spec and its kind " + t.getAssetKind() + " matches no kind of agent "
                    + t.getProducedBy() + "; set the template's print spec or a kind that agent makes";
            throw new IllegalArgumentException("Template " + t.getId() + " cannot be designed: " + why);
        }
        PrintTemplate c = new PrintTemplate();
        c.setId(t.getId());
        c.setName(t.getName() == null ? k.get().label() : t.getName());
        c.setCategory(t.getCategory() == null ? k.get().category() : t.getCategory());
        c.setAssetKind(t.getAssetKind() == null || t.getAssetKind().isBlank() ? k.get().id() : t.getAssetKind());
        c.setActive(t.isActive());
        c.setDigitalOnly(t.isDigitalOnly() || k.get().digital());
        c.setPrintSpecJson(k.get().specJson());
        c.setOptionsSchemaJson(t.getOptionsSchemaJson());
        c.setMockupsJson(t.getMockupsJson());
        c.setProducedBy(t.getProducedBy());
        return c;
    }

    /**
     * True when {@link #designForTemplate} can run for this template: it names an installed asset
     * agent, and has a print spec of its own or its kind resolves to a default one.
     */
    public boolean canDesign(PrintTemplate template) {
        if (template == null || template.getProducedBy() == null) return false;
        try {
            assetAgent(template.getProducedBy());
            withDefaults(template);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private AssetResult run(CoreAgent agent, PrintTemplate template, Optional<AssetKindCatalog.AssetKind> kindInfo,
                            String label, AssetRequest req) {
        List<String> warnings = new ArrayList<>();
        PrintSpec spec = PrintSpec.parse(template.getPrintSpecJson(), mapper);
        LayoutFamily family = Optional.ofNullable(LayoutFamily.parse(spec.layout()))
            .orElse(kinds.familyFor(template.getAssetKind(), template.getProducedBy()));

        ai.genesisbrands.service.ClientBrand clientBrand = brands.brand(req.clientRef()).orElse(null);
        BrandTokens brand;
        if (req.clientRef() == null || req.clientRef().isBlank()) {
            brand = BrandTokens.sampleBrand();
        } else {
            brand = brands.forClient(req.clientRef()).orElse(null);
            if (brand == null) {
                warnings.add("This client has no brand yet; the sample brand was used.");
                brand = BrandTokens.sampleBrand();
            }
        }

        // Orchestrator: the art brief from the brand foundation, the brand kit, Layer 1 best practice
        // for this type, tagged training and the Brain. Every origin goes through it.
        Decoration decoration = Decoration.of(template.getPrintSpecJson());
        ProductArtDirector.ArtBrief art = ProductArtDirector.ArtBrief.NONE;
        if (director != null) {
            art = director.direct(new ProductArtDirector.Ask(req.kind(), label, agent.agentId(), spec,
                family.name().toLowerCase(Locale.ROOT), brand, clientBrand, req.clientRef(), req.direction(),
                req.hints(), req.feedback(), decoration, currentDesign(req)));
            log.info("Art brief for {} ({}): {}", label, req.kind(),
                art.isEmpty() ? "none" : String.join(", ", art.sources()));
            if (art.logoVersion() != null && clientBrand != null) {
                brand = brands.forClient(req.clientRef(), art.logoVersion(), art.colourway()).orElse(brand);
            }
        }

        String brief = brief(req, spec, family, label, brand, kindInfo.map(AssetKindCatalog.AssetKind::hints).orElse(""),
            decoration) + art.text();
        String liveSubject = req.clientRef();
        Map<String, Object> content = ask(agent.agentId(), revisionPrompt(brief, req.previousContent(), req.feedback()), liveSubject);
        ChangeReport report = new ChangeReport();
        report.add(content);

        // Judge the rendered proof, not just the plan: render, look, revise (at most twice).
        List<Review> reviews = new ArrayList<>();
        String evaluatorKey = agent.agentId() + "-evaluator";
        int attempts = Math.max(1, agentProperties.get(agent.agentId()).getMaxIterations());
        int revisions = Math.min(MAX_PROOF_REVISIONS, attempts - 1);
        boolean reviewing = agentProperties.has(evaluatorKey) && revisions > 0;
        Map<String, Object> clean = FaceContent.clean(content);
        ProductArtDirector.ArtBrief grounded = groundedLogo(art, clientBrand, brand, spec, family, clean, req.kind());
        if (grounded != art) {
            art = grounded;
            brand = brands.forClient(req.clientRef(), art.logoVersion(), art.colourway()).orElse(brand);
        }
        DefaultLayoutRenderer.RenderSet out = renderer.renderAll(template, brand.toMap(), clean, req.proof());
        String flag = null;
        // A product printed without a background gets its logo in a light or dark version per
        // product colour, so the reviewer must not doubt contrast on colours the proof does not show.
        String toneNote = ai.genesisbrands.fulfilment.library.DesignTones.supports(template) ? TONE_NOTE : "";
        if (reviewing) {
            // Each review that asks for changes buys one revision; the last revision gets one more
            // look, so a design the reviewer still doubts says so instead of passing silently.
            boolean revised = false;
            for (int round = 1; round <= revisions; round++) {
                Review r = review(evaluatorKey, brief + toneNote, content, round, liveSubject, art.bestPractice(), proofImages(out, decoration));
                reviews.add(r);
                log.info("{} round {} for {}: {}", evaluatorKey, round, label, r.verdict());
                revised = false;
                if (!"REVISE".equals(r.verdict())) break;
                String fb = r.summary() + (r.issues().isEmpty() ? "" : "\n- " + String.join("\n- ", r.issues()));
                // The agent only writes words; which logo is placed is the director's call, so a
                // logo complaint goes back to the director unless the client pinned the version.
                if (director != null && logoRelated(fb) && req.direction().logoVersion() == null) {
                    ProductArtDirector.ArtBrief again = director.direct(new ProductArtDirector.Ask(req.kind(), label,
                        agent.agentId(), spec, family.name().toLowerCase(Locale.ROOT), brand, clientBrand, req.clientRef(),
                        req.direction(), req.hints(), joinFeedback(req.feedback(), "The reviewer of the proof said: " + fb),
                        decoration, currentDesign(req)));
                    if (!again.isEmpty()) {
                        log.info("Art brief redone for {} after a logo review: {} -> {}", label, art.logoVersion(), again.logoVersion());
                        art = again;
                        if (art.logoVersion() != null && clientBrand != null) {
                            brand = brands.forClient(req.clientRef(), art.logoVersion(), art.colourway()).orElse(brand);
                        }
                        brief = brief(req, spec, family, label, brand, kindInfo.map(AssetKindCatalog.AssetKind::hints).orElse(""),
                            decoration) + art.text();
                    }
                }
                // the client's own change stays asked in every review round, not only the first
                content = ask(agent.agentId(), revisionPrompt(brief, content,
                    joinFeedback(req.feedback(), "The reviewer of the proof said: " + fb)), liveSubject);
                report.add(content);
                clean = FaceContent.clean(content);
                grounded = groundedLogo(art, clientBrand, brand, spec, family, clean, req.kind());
                if (grounded != art) {
                    art = grounded;
                    brand = brands.forClient(req.clientRef(), art.logoVersion(), art.colourway()).orElse(brand);
                }
                out = renderer.renderAll(template, brand.toMap(), clean, req.proof());
                revised = true;
            }
            if (revised) {
                Review last = review(evaluatorKey, brief + toneNote, content, revisions + 1, liveSubject, art.bestPractice(),
                    proofImages(out, decoration));
                reviews.add(last);
                log.info("{} final look for {}: {}", evaluatorKey, label, last.verdict());
                if ("REVISE".equals(last.verdict())) {
                    flag = last.summary() == null || last.summary().isBlank() ? "The reviewer still has doubts about this design."
                        : last.summary();
                    warnings.add("Still flagged by the reviewer: " + flag);
                }
            }
        }
        LayoutContent laid = LayoutContent.from(content);
        if (out.pdf() == null) warnings.add("This app has no headless browser, so only HTML was rendered (PDF and PNG need Playwright).");

        String assetId = null;
        if (req.store()) {
            if (req.clientRef() == null || req.clientRef().isBlank()) {
                warnings.add("Not saved: a client is needed to save an asset.");
            } else {
                List<ai.genesisbrands.fulfilment.render.OfficeFiles.Extra> extras = office == null ? List.of()
                    : office.make(req.kind(), brand, clean);
                assetId = save(req, agent.agentId(), template, label, laid, clean, out, direction(art, reviews, req, flag), extras);
            }
        }
        boolean asked = req.feedback() != null && !req.feedback().isBlank();
        return new AssetResult(assetId, agent.agentId(), req.kind(), label, clean, out.html(), out.pdf(), out.previewPng(),
            out.printPng(), reviews, warnings, asked ? report.leftOut() : List.of(), asked ? report.changeMade() : null);
    }

    /**
     * What the designer said about a requested change across its answers: every detail it left
     * out for want of the client's information (in order, once each), and the last answer's word
     * on how much of the change it made. The fields never reach the layout ({@link FaceContent#clean}).
     */
    static final class ChangeReport {
        private static final int MAX_ITEMS = 5;
        private final java.util.LinkedHashMap<String, String> leftOut = new java.util.LinkedHashMap<>();
        private String changeMade;

        void add(Map<String, Object> answer) {
            if (answer == null) return;
            if (answer.get("needsFromClient") instanceof List<?> needs) {
                for (Object n : needs) {
                    if (!(n instanceof String s)) continue;
                    String t = s.replaceAll("\\s+", " ").trim();
                    if (t.isEmpty() || t.length() > 80 || leftOut.size() >= MAX_ITEMS) continue;
                    leftOut.putIfAbsent(t.toLowerCase(Locale.ROOT), t);
                }
            }
            if (answer.get("changeMade") instanceof String m) {
                String v = m.trim().toLowerCase(Locale.ROOT);
                if (v.equals("all") || v.equals("some") || v.equals("none")) changeMade = v;
            }
        }

        List<String> leftOut() {
            return List.copyOf(leftOut.values());
        }

        String changeMade() {
            return changeMade;
        }
    }

    /** The agent bean, which must be a CREATE agent with asset kinds. */
    public CoreAgent assetAgent(String agentId) {
        return agents.orderedStream()
            .filter(a -> a.agentId().equals(agentId))
            .filter(a -> a.outputMode() == OutputMode.CREATE && !a.producesAssetKinds().isEmpty())
            .findFirst()
            .orElseThrow(() -> new IllegalArgumentException("No asset agent " + agentId));
    }

    /** The template to lay out on: the given one, the first active one for the kind, or the kind's default. */
    public PrintTemplate template(String kind, String templateId) {
        if (templateId != null && !templateId.isBlank()) {
            PrintTemplate t = templates.findById(templateId)
                .orElseThrow(() -> new IllegalArgumentException("No template " + templateId));
            if (!kind.equals(t.getAssetKind())) throw new IllegalArgumentException("Template " + templateId + " is not a " + kind);
            if (t.getPrintSpecJson() == null || t.getPrintSpecJson().isBlank()) {
                throw new IllegalArgumentException("Template " + templateId + " has no print spec");
            }
            return t;
        }
        for (PrintTemplate t : templates.findByAssetKindAndActiveTrue(kind)) {
            if (t.getPrintSpecJson() != null && !t.getPrintSpecJson().isBlank()) return t;
        }
        AssetKindCatalog.AssetKind k = kinds.find(kind)
            .orElseThrow(() -> new IllegalArgumentException("No template or default layout for " + kind));
        PrintTemplate t = new PrintTemplate();
        t.setName(k.label());
        t.setCategory(k.category());
        t.setAssetKind(kind);
        t.setDigitalOnly(k.digital());
        t.setPrintSpecJson(k.specJson());
        t.setProducedBy(k.agentId());
        return t;
    }

    // ---- Prompts ---------------------------------------------------------------------------

    static final String CONTRACT = """
        # Output
        Reply with ONE JSON object and nothing else (no prose, no code fence). Every field is optional;
        leave out what this piece does not need. Never put markup in text fields.
        {
          "variant": one of the layout's variants (below),
          "headline": the main line (a person's name on a business card),
          "subhead": a supporting line (job title, offer, date),
          "body": short supporting copy; use \\n between paragraphs,
          "cta": a call to action,
          "contact": {"name","title","phone","email","web","address"},
          "items": [{"label","value","detail"}] for menus, price lists, invoice lines, agendas,
          "background": the background colour role: "paper", "primary", "secondary", "accent" or "neutral",
          "accent": the colour role for rules and buttons,
          "motif": "none", "dots", "stripes", "grid", "waves", "chevrons", "circles" or "corner",
          "motifScale": 0.4 to 3 (pattern size),
          "showLogo": true or false,
          "logoScale": 0.6 to 2.2, the logo's size against the layout's usual size (1). Set it when
                       the art direction gives the logo a size or a role (a hero mark wants 1.6 to 2.2),
          "icons": [{"name","svg"}] only for icon sets and graphic elements: simple single-colour SVG
                   using currentColor, viewBox 0 0 24 24, no scripts, no text, no external references,
          "rationale": one or two sentences on the design choices,
          "panels": {"<panel key>": {same fields}} for a folded side: one object per panel,
          "faces": {"<side key>": {same fields, and "panels"}} for every side after the first
        }
        The top-level fields are the first side listed under Sides. Design every side and every
        panel the Sides section lists; a side you leave out is printed with just the logo.
        Use only details given in the brief or the brand. Where a real detail is missing (a surname,
        phone, address, price), leave that field out: never write a placeholder, a sample number or
        brackets such as "[phone]". The client adds their own details before printing.
        """;

    String brief(AssetRequest req, PrintSpec spec, LayoutFamily family, String label, BrandTokens b, String kindHints) {
        return brief(req, spec, family, label, b, kindHints, Decoration.PRINT);
    }

    String brief(AssetRequest req, PrintSpec spec, LayoutFamily family, String label, BrandTokens b, String kindHints,
                 Decoration decoration) {
        StringBuilder s = new StringBuilder(3000);
        s.append("# Asset\n").append(label).append(" (kind: ").append(req.kind()).append(")\n");
        String unit = spec.unit().name().toLowerCase(Locale.ROOT);
        s.append("Size: ").append(num(spec.trimW())).append(" × ").append(num(spec.trimH())).append(' ').append(unit).append(" trim");
        if (spec.digital()) {
            s.append(", screen only (RGB).\n");
        } else {
            s.append(", ").append(num(spec.bleed())).append(' ').append(unit).append(" bleed, ")
                .append(num(spec.safe())).append(' ').append(unit).append(" safe zone, ").append(spec.colourMode())
                .append(spec.rasterPrintFile() ? ", printed from a " + spec.dpi() + " dpi image" : ", printed from PDF").append(".\n");
        }
        if (spec.transparent()) s.append("The design prints on the product itself with no background panel.\n");
        if (!decoration.designNote().isEmpty()) s.append(decoration.designNote()).append('\n');
        s.append("Layout: ").append(family.name().toLowerCase(Locale.ROOT)).append(", variants: ")
            .append(String.join(", ", family.variants())).append(".\n\n");
        s.append(sides(spec));
        s.append("# Brand\nName: ").append(b.name()).append(" (as written: never add a legal form such as Ltd or LLC)\n");
        if (!b.tagline().isEmpty()) s.append("Tagline: ").append(b.tagline()).append('\n');
        s.append("Colours: primary ").append(b.primary()).append(", secondary ").append(b.secondary()).append(", accent ")
            .append(b.accent()).append(", neutral ").append(b.neutral()).append(", paper ").append(b.paper()).append('\n');
        s.append("Fonts: headings ").append(b.headingFont()).append(", body ").append(b.bodyFont()).append('\n');
        s.append("Logo: ").append(b.hasLogo() ? "available, placed by the layout" : "none yet (the layout sets the name as a wordmark)").append("\n\n");
        s.append(personSection(req.clientRef()));
        if (kindHints != null && !kindHints.isBlank()) s.append("# What good looks like for this piece\n").append(kindHints).append("\n\n");
        if (req.hints() != null && !req.hints().isBlank()) s.append("# Client direction\n").append(req.hints().trim()).append("\n\n");
        return s.toString();
    }

    /** The printed sides and folded panels, when there is more than one plain side; else empty. */
    static String sides(PrintSpec spec) {
        List<PrintSpec.Face> faces = spec.faces();
        if (faces.size() < 2 && faces.stream().noneMatch(PrintSpec.Face::folded)) return "";
        String unit = spec.unit().name().toLowerCase(Locale.ROOT);
        StringBuilder s = new StringBuilder("# Sides\n");
        for (int i = 0; i < faces.size(); i++) {
            PrintSpec.Face f = faces.get(i);
            s.append("- ").append(f.key()).append(" (").append(f.label()).append(')')
                .append(i == 0 ? ": the top-level fields" : ": faces." + f.key());
            if (f.folded()) {
                s.append(", folded into panels, left to right:");
                for (PrintSpec.Panel p : f.panels()) {
                    s.append(' ').append(p.key()).append(" (").append(p.label()).append(", ")
                        .append(num(p.w())).append(' ').append(unit).append(" wide)");
                }
                s.append(". Give each panel its own fields under \"panels\"; each is laid out on its own.");
            }
            s.append('\n');
        }
        s.append("Plan the sides together: one idea across them, the main message on the first side, ")
            .append("details (contact, lists) on the others, no copy repeated word for word.\n\n");
        return s.toString();
    }

    private String revisionPrompt(String brief, Map<String, Object> previous, String feedback) {
        StringBuilder s = new StringBuilder(brief);
        if (previous != null && !previous.isEmpty()) {
            s.append("# Previous version\n").append(json(previous)).append("\n\n");
        }
        if (feedback != null && !feedback.isBlank()) {
            s.append("# Change requested\n").append(feedback.trim()).append("\nKeep what works; change what the feedback asks.\n\n");
            return s.append(CONTRACT).append(CHANGE_REPORT).toString();
        }
        return s.append(CONTRACT).toString();
    }

    /** Asked only with a change: lets the client see what was left out, and not pay for a change that could not be made. */
    static final String CHANGE_REPORT = """
        Because a change was requested, add two more fields to the same JSON object:
          "changeMade": "all", "some" or "none": how much of the client's own change (not the
                        reviewer's notes) this version makes,
          "needsFromClient": the details the client's change asks for that you left out because neither
                        the brief nor the brand gives them, each in a few plain words the client would
                        use (for example "flavour notes", "the price", "your phone number"); [] when
                        nothing was left out. Never invent these details to avoid listing them.
        """;

    private Map<String, Object> ask(String agentId, String prompt, String liveSubject) {
        String reply = model.generate(agentId, prompt, liveSubject);
        Map<String, Object> m = parseJson(reply);
        if (m == null) throw new IllegalStateException("The " + agentId + " agent did not return layout JSON");
        return m;
    }

    private Review review(String evaluatorKey, String brief, Map<String, Object> content, int round, String liveSubject,
                          String bestPractice, List<byte[]> images) {
        StringBuilder in = new StringBuilder(brief).append("# Candidate content\n").append(json(content)).append("\n\n");
        String rubric = rubric();
        if (rubric != null) in.append("# Rubric\n").append(rubric).append("\n\n");
        if (bestPractice != null && !bestPractice.isBlank()) {
            in.append("# Best practice for this product\n").append(bestPractice).append("\n\n");
        }
        if (!images.isEmpty()) {
            in.append("# Rendered proof\nThe attached image").append(images.size() > 1 ? "s are the rendered sides, in order" : " is the rendered piece")
                .append(". Judge what you see: logo version, colour way and contrast against the background, ")
                .append("legibility at the real size, crowding, anything near the trim or print-area edge, and whether ")
                .append("it follows the art direction. Name concrete fixes in terms of the content fields.\n\n");
        }
        in.append("""
            # Output
            Reply with ONE JSON object: {"verdict": "ACCEPT" or "REVISE", "summary": "...",
            "revision": {"feedback": "...", "specificIssues": ["..."]}}. ACCEPT unless a fix would
            clearly improve the printed piece.
            """);
        try {
            Map<String, Object> m = parseJson(model.generate(evaluatorKey, in.toString(), liveSubject, images));
            if (m == null) return new Review(round, "ACCEPT", "Evaluator reply was not JSON; accepted as is.", List.of());
            String verdict = String.valueOf(m.getOrDefault("verdict", "ACCEPT")).trim().toUpperCase(Locale.ROOT);
            List<String> issues = new ArrayList<>();
            String summary = m.get("summary") == null ? "" : m.get("summary").toString();
            if (m.get("revision") instanceof Map<?, ?> rev) {
                if (rev.get("feedback") != null && summary.isBlank()) summary = rev.get("feedback").toString();
                else if (rev.get("feedback") != null) summary = summary + " " + rev.get("feedback");
                if (rev.get("specificIssues") instanceof List<?> l) l.forEach(o -> issues.add(String.valueOf(o)));
            }
            return new Review(round, "REVISE".equals(verdict) ? "REVISE" : "ACCEPT", summary.trim(), List.copyOf(issues));
        } catch (RuntimeException e) {
            log.warn("{} failed on round {}: {}", evaluatorKey, round, e.getMessage());
            return new Review(round, "ACCEPT", "Evaluator unavailable; accepted as is.", List.of());
        }
    }

    /** The proof images to review: every side when there are several, else the preview; at most 4. */
    /**
     * The proof images, and for a stitched or engraved product the design as it will be made: the
     * reviewer must see what the stitching keeps, not only the flat artwork.
     */
    static List<byte[]> proofImages(DefaultLayoutRenderer.RenderSet out, Decoration decoration) {
        List<byte[]> images = new ArrayList<>(proofImages(out));
        if (decoration == null || (!decoration.embroidery() && !decoration.engraving()) || images.isEmpty()) return images;
        try {
            java.awt.image.BufferedImage flat = MockupCompositor.read(images.get(0));
            java.awt.image.BufferedImage made = decoration.embroidery()
                ? EmbroideryLook.apply(flat, decoration.threads())
                : EngravingLook.apply(flat, EngravingLook.tone(decoration.tone()));
            if (images.size() >= 4) images.remove(images.size() - 1);
            images.add(MockupCompositor.encode(made, "png"));
        } catch (Exception e) {
            log.warn("Could not make the {} look for review: {}", decoration.method(), e.getMessage());
        }
        return images;
    }

    static List<byte[]> proofImages(DefaultLayoutRenderer.RenderSet out) {
        List<byte[]> images = new ArrayList<>();
        if (out.faces() != null && out.faces().size() > 1) {
            for (DefaultLayoutRenderer.FaceRender f : out.faces()) {
                if (f.previewPng() != null && images.size() < 4) images.add(f.previewPng());
            }
        }
        if (images.isEmpty() && out.previewPng() != null) images.add(out.previewPng());
        return images;
    }

    static final String TONE_NOTE = """
        # Product colours
        This design prints without a background on products sold in several colours. The logo is
        switched automatically to a light or dark version for each product colour where the proof's
        colours would be hard to see, so do not ask for changes because of contrast against product
        colours the proof does not show.

        """;

    /** What directed this design, kept beside it so the client and the Consultant can see why. */
    private static final java.util.regex.Pattern LOGO_WORDS = java.util.regex.Pattern.compile(
        "(?i)\\b(logo|logos|symbol|wordmark|lockup|monogram|icon|legal form|ltd|llc|inc)\\b");

    /** True when a review's complaint is about the logo: which version, its crop, or the name it spells. */
    /**
     * The art brief with its logo's colour way fitted to the ground the design puts it on: a dark
     * logo the designer set on a dark page takes the version's reversed file, and the other way
     * round. A design with no background keeps its logo; its tone follows the product colour.
     */
    static ProductArtDirector.ArtBrief groundedLogo(ProductArtDirector.ArtBrief art,
                                                    ai.genesisbrands.service.ClientBrand clientBrand, BrandTokens brand,
                                                    PrintSpec spec, LayoutFamily family, Map<String, Object> content) {
        return groundedLogo(art, clientBrand, brand, spec, family, content, null);
    }

    /** As above, for a kind that sets its own ground (a letterhead is always on white paper). */
    static ProductArtDirector.ArtBrief groundedLogo(ProductArtDirector.ArtBrief art,
                                                    ai.genesisbrands.service.ClientBrand clientBrand, BrandTokens brand,
                                                    PrintSpec spec, LayoutFamily family, Map<String, Object> content,
                                                    String kind) {
        if (clientBrand == null || brand == null || art == null) return art;
        // The ground the renderer will draw, not the one the agent named (a signature is always on paper).
        LayoutContent c = LayoutContent.from(ai.genesisbrands.fulfilment.render.DefaultLayoutRenderer.forKind(kind, content));
        if (!c.showLogo() || LayoutComposer.transparent(spec, c)) return art;
        String version = art.logoVersion();
        if (version == null) {
            version = clientBrand.logos().stream().filter(ai.genesisbrands.service.ClientBrand.LogoVersion::primary)
                .map(ai.genesisbrands.service.ClientBrand.LogoVersion::key).findFirst().orElse(null);
        }
        ai.genesisbrands.service.ClientBrand.LogoVersion v = clientBrand.logo(version);
        if (v == null) return art;
        String placed = art.colourway() == null ? "full" : art.colourway();
        String way = LayoutComposer.colourwayOn(v.files().keySet(), placed, LayoutComposer.logoGround(brand, family, c, kind));
        if (way.equals(placed)) return art;
        log.info("Logo {} placed {} instead of {} so it reads on its ground", version, way, placed);
        ProductArtDirector.ArtBrief a = art.withColourway(way);
        return art.logoVersion() == null ? new ProductArtDirector.ArtBrief(a.text(), version, way, a.bestPractice(),
            a.sources(), a.raw()) : a;
    }

    static boolean logoRelated(String feedback) {
        return feedback != null && LOGO_WORDS.matcher(feedback).find();
    }

    /** The design being revised, as JSON for the art director, or null for a new design. */
    private String currentDesign(AssetRequest req) {
        Map<String, Object> p = req.previousContent();
        return p == null || p.isEmpty() ? null : json(p);
    }

    private static String joinFeedback(String client, String reviewer) {
        return client == null || client.isBlank() ? reviewer : client.trim() + "\n" + reviewer;
    }

    static Map<String, Object> direction(ProductArtDirector.ArtBrief art, List<Review> reviews, AssetRequest req, String flag) {
        Map<String, Object> d = new java.util.LinkedHashMap<>();
        if (flag != null) d.put("flagged", flag);
        d.put("origin", req.direction().origin());
        if (art.logoVersion() != null) d.put("logoVersion", art.logoVersion());
        if (art.colourway() != null) d.put("colourway", art.colourway());
        if (!art.raw().isEmpty()) d.put("brief", art.raw());
        d.put("sources", art.sources());
        List<Map<String, Object>> rs = new ArrayList<>();
        for (Review r : reviews) {
            rs.add(Map.of("round", r.round(), "verdict", r.verdict(), "summary", r.summary() == null ? "" : r.summary()));
        }
        d.put("reviews", rs);
        return d;
    }

    private String rubric() {
        if (rubricModule == null || rubricModule.isBlank()) return null;
        Layer1Service l1 = layer1.getIfAvailable();
        if (l1 == null) return null;
        try {
            return l1.getModule(rubricModule);
        } catch (RuntimeException e) {
            log.warn("Asset rubric module {} not found: {}", rubricModule, e.getMessage());
            return null;
        }
    }

    // ---- Storage ---------------------------------------------------------------------------

    private String save(AssetRequest req, String agentId, PrintTemplate template, String label, LayoutContent laid,
                        Map<String, Object> content, DefaultLayoutRenderer.RenderSet out, Map<String, Object> direction,
                        List<ai.genesisbrands.fulfilment.render.OfficeFiles.Extra> extras) {
        String id = UUID.randomUUID().toString();
        String client = req.clientRef();
        List<ClientAssetStore.StoredFormat> formats = new ArrayList<>();
        String previewKey = null;
        try {
            if (out.pdf() != null) formats.add(new ClientAssetStore.StoredFormat("pdf", "application/pdf", store.put(client, id, "pdf", out.pdf())));
            if (out.previewPng() != null) {
                previewKey = store.put(client, id, "png", out.previewPng());
                formats.add(new ClientAssetStore.StoredFormat("png", "image/png", previewKey));
            }
            if (out.printPng() != null) formats.add(new ClientAssetStore.StoredFormat("print-png", "image/png", store.put(client, id, "print-png", out.printPng())));
            formats.add(new ClientAssetStore.StoredFormat("html", "text/html",
                store.put(client, id, "html", out.html().getBytes(StandardCharsets.UTF_8))));
            List<DefaultLayoutRenderer.FaceRender> faces = out.faces();
            boolean several = faces.size() > 1 || out.spec().faces().stream().anyMatch(PrintSpec.Face::folded);
            if (several) {
                List<Map<String, String>> index = new ArrayList<>();
                for (DefaultLayoutRenderer.FaceRender f : faces) {
                    if (f.previewPng() == null) continue;
                    String fmt = "face-" + f.key();
                    formats.add(new ClientAssetStore.StoredFormat(fmt, "image/png", store.put(client, id, fmt + ".png", f.previewPng())));
                    if (f.printPng() != null && faces.size() > 1) {
                        String pf = "print-png-" + f.key();
                        formats.add(new ClientAssetStore.StoredFormat(pf, "image/png", store.put(client, id, pf + ".png", f.printPng())));
                    }
                    index.add(Map.of("key", f.key(), "label", f.label(), "format", fmt));
                }
                if (!index.isEmpty()) {
                    formats.add(new ClientAssetStore.StoredFormat("faces", "application/json",
                        store.put(client, id, "faces.json", mapper.writeValueAsBytes(index))));
                }
            }
            for (ai.genesisbrands.fulfilment.render.OfficeFiles.Extra x : extras) {
                formats.add(new ClientAssetStore.StoredFormat(x.key(), x.mime(), store.put(client, id, x.key(), x.bytes())));
            }
            formats.add(new ClientAssetStore.StoredFormat("content", "application/json",
                store.put(client, id, "content.json", mapper.writeValueAsBytes(content))));
            if (direction != null) {
                formats.add(new ClientAssetStore.StoredFormat("direction", "application/json",
                    store.put(client, id, "direction.json", mapper.writeValueAsBytes(direction))));
            }
        } catch (Exception e) {
            throw new IllegalStateException("Could not store the asset: " + e.getMessage(), e);
        }
        ClientAsset a = new ClientAsset();
        a.setId(id);
        a.setClientRef(client);
        a.setKind(req.kind());
        a.setLabel(laid.headline() == null ? label : clip(label + ": " + laid.headline(), 200));
        a.setFormatsJson(json(formats));
        a.setPreviewKey(previewKey);
        a.setTemplateId(template.getId());
        a.setProducedBy(agentId);
        a.setStage(ClientAsset.STAGE_READY);
        a.setWorkspaceId(activeWorkspace(client));
        if (direction != null && direction.get("flagged") instanceof String f) a.setReviewNote(clip(f, 500));
        assets.save(a);
        return id;
    }

    // ---- JSON ------------------------------------------------------------------------------

    /** Lenient: strips code fences and prose around the object, and tolerates trailing commas. */
    Map<String, Object> parseJson(String reply) {
        if (reply == null) return null;
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) return null;
        String body = reply.substring(start, end + 1).replaceAll(",(\\s*[}\\]])", "$1");
        try {
            return mapper.readValue(body, new TypeReference<>() {});
        } catch (Exception e) {
            log.warn("Unparseable layout JSON: {}", e.getMessage());
            return null;
        }
    }

    private String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (Exception e) {
            return String.valueOf(o);
        }
    }

    private static String num(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "");
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
