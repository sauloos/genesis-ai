package ai.genesisbrands.service;

import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.model.Brand;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.QuestionnaireAnswer;
import ai.genesisbrands.model.QuestionnaireQuestion;
import ai.genesisbrands.model.QuestionnaireResponse;
import ai.genesisbrands.repository.BrandRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.repository.QuestionnaireAnswerRepository;
import ai.genesisbrands.repository.QuestionnaireQuestionRepository;
import ai.genesisbrands.repository.QuestionnaireResponseRepository;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Genesis Brands' {@link ConsultantSubjectProvider}: a consultant conversation is scoped
 * to a {@link Brand} (the admin/Playground "pure consultant" sandbox), or — for the
 * customer-facing chat — to a client's own {@link Engagement}, addressed by the synthetic
 * id {@code "engagement:" + engagementId} (see {@code ClientConsultantController}, the only
 * caller that ever constructs such an id; it is never accepted from a client request).
 * Its presence as a bean is what turns on {@code ConsultantService}
 * (see {@code ConsultantServiceConfiguration} in brain-engine-core).
 */
@Component
public class BrandConsultantSubjectProvider implements ConsultantSubjectProvider {

    private static final String ENGAGEMENT_PREFIX = "engagement:";

    private final BrandRepository brandRepo;
    private final EngagementRepository engagementRepo;
    private final QuestionnaireResponseRepository questionnaireResponseRepo;
    private final QuestionnaireQuestionRepository questionnaireQuestionRepo;
    private final QuestionnaireAnswerRepository questionnaireAnswerRepo;
    private final ObjectMapper objectMapper;
    private final PurposePlaybookContextService playbookContext;
    private final DirectionEntitlements entitlements;

    public BrandConsultantSubjectProvider(BrandRepository brandRepo, EngagementRepository engagementRepo,
                                           QuestionnaireResponseRepository questionnaireResponseRepo,
                                           QuestionnaireQuestionRepository questionnaireQuestionRepo,
                                           QuestionnaireAnswerRepository questionnaireAnswerRepo,
                                           ObjectMapper objectMapper,
                                           PurposePlaybookContextService playbookContext,
                                           DirectionEntitlements entitlements) {
        this.entitlements = entitlements;
        this.playbookContext = playbookContext;
        this.brandRepo = brandRepo;
        this.engagementRepo = engagementRepo;
        this.questionnaireResponseRepo = questionnaireResponseRepo;
        this.questionnaireQuestionRepo = questionnaireQuestionRepo;
        this.questionnaireAnswerRepo = questionnaireAnswerRepo;
        this.objectMapper = objectMapper;
    }

    @Override
    public ConsultantSubject find(String subjectId) {
        if (subjectId.startsWith(ENGAGEMENT_PREFIX)) {
            return findFromEngagement(subjectId.substring(ENGAGEMENT_PREFIX.length()));
        }
        Brand brand = brandRepo.findById(subjectId)
            .orElseThrow(() -> new IllegalArgumentException("Brand not found: " + subjectId));
        return new ConsultantSubject(brand.getId(), brand.getName(), brand.getIndustry(), brand.getAudience(), brand.getBrief());
    }

    /**
     * One-tap questions for the client's empty chat, built from what their engagement holds:
     * before choosing, help choosing; after, putting the chosen identity to work. The admin
     * sandbox subjects get none.
     */
    @Override
    public List<String> suggestedPrompts(String subjectId) {
        if (subjectId == null || !subjectId.startsWith(ENGAGEMENT_PREFIX)) return List.of();
        Engagement e = engagementRepo.findById(subjectId.substring(ENGAGEMENT_PREFIX.length())).orElse(null);
        if (e == null) return List.of();
        DirectionOutput dir;
        try {
            dir = chosenDirection(e).orElse(null);
        } catch (IllegalStateException ex) {
            dir = null;
        }
        if (dir == null) {
            if (e.getResultsJson() == null || e.getResultsJson().isBlank()) {
                return List.of(
                    "What did my discovery answers say about my brand?",
                    "Who is my ideal customer, based on what I told you?",
                    "What happens next while my brand is being created?");
            }
            return List.of(
                "Which direction fits my business best, and why?",
                "What is the real difference between my directions?",
                "Which direction will my customers respond to most?");
        }
        List<String> out = new ArrayList<>();
        String tagline = dir.copy() == null ? null : dir.copy().tagline();
        if (tagline != null && !tagline.isBlank()) {
            out.add("Where should I use my tagline \"" + (tagline.length() > 60 ? tagline.substring(0, 60) + "…" : tagline) + "\"?");
        }
        out.add("Write an Instagram post in my brand voice");
        out.add("Which of my colours should lead on my website?");
        out.add("What should I do first to launch my brand?");
        return out;
    }

    /**
     * Reduces a client's own chosen-direction output into a {@link ConsultantSubject},
     * grounding the customer-aware chat in their real tagline/tone/palette/logo/playbook
     * instead of an arbitrary Brand sandbox row.
     */
    private ConsultantSubject findFromEngagement(String engagementId) {
        Engagement e = engagementRepo.findById(engagementId)
            .orElseThrow(() -> new IllegalArgumentException("Engagement not found: " + engagementId));

        DirectionOutput dir = chosenDirection(e).orElse(null);
        if (dir == null) {
            return beforeADirectionIsChosen(e);
        }
        var brand = dir.brief().brand();
        return new ConsultantSubject(
            ENGAGEMENT_PREFIX + engagementId,
            brand.name(), brand.industry(), brand.targetAudience(),
            buildDiscoveryContext(e) + buildBrief(dir) + buildAlternates(e, dir)
        );
    }

    /**
     * The client's other owned directions, compact and marked secondary: the chosen one is their
     * brand, these are what they could switch to. Directions outside their package are left out
     * entirely, so the chat never describes (or offers to change) work they have not bought.
     */
    /** The name forms, so the Consultant can explain them and change the descriptor with set_descriptor. */
    static void appendNames(StringBuilder sb, ai.genesisbrands.agent.copy.CopyOutput.NameSystem names) {
        appendNames(sb, names, null);
    }

    static void appendNames(StringBuilder sb, ai.genesisbrands.agent.copy.CopyOutput.NameSystem names, String brandName) {
        if (names == null || names.descriptor() == null) return;
        sb.append("Descriptor (what they do, shown under the name on signs and labels): ").append(names.descriptor())
          .append("client".equals(names.chosenBy()) ? " (chosen by the client)" : " (our recommendation, not yet confirmed)").append("\n");
        if (brandName != null && !brandName.isBlank()) {
            String shown = ai.genesisbrands.agent.core.BrandNames.descriptorBeside(brandName, names.descriptor());
            sb.append("Under the name it reads: ").append(shown == null ? "(nothing; the name already says it)" : shown)
              .append(". Full name in text: ").append(ai.genesisbrands.agent.core.BrandNames.fullName(brandName, names.descriptor()))
              .append(". Words the name already says are never repeated.\n");
        }
        if (names.descriptors() != null && !names.descriptors().isEmpty()) {
            sb.append("Descriptor options proposed: ").append(names.descriptors().stream()
                .map(ai.genesisbrands.agent.copy.CopyOutput.Descriptor::text).collect(Collectors.joining(", "))).append("\n");
        }
        if (names.legalName() != null && !names.legalName().isBlank()) {
            sb.append("Legal name (invoices only, never on designs): ").append(names.legalName()).append("\n");
        }
    }

    String buildAlternates(Engagement e, DirectionOutput chosen) {
        List<DirectionOutput> others;
        try {
            others = objectMapper.readValue(e.getResultsJson(), EngagementResults.class).directions().stream()
                .filter(d -> !d.direction().equalsIgnoreCase(chosen.direction()))
                .filter(d -> entitlements == null || entitlements.owns(e, d.direction()))
                .toList();
        } catch (Exception ex) {
            return "";
        }
        if (others.isEmpty()) return "";
        var sb = new StringBuilder("\n## Other directions in the client's package (secondary)\n")
            .append("The chosen direction above is their brand; default to it. These alternates are theirs too: ")
            .append("mention them only when the client asks or a comparison helps. Pass a direction's key to a ")
            .append("tool only when the client clearly means that direction.\n");
        for (DirectionOutput d : others) {
            sb.append("- ").append(d.direction());
            if (d.copy() != null && d.copy().tagline() != null) sb.append(": tagline \"").append(d.copy().tagline()).append('"');
            if (d.visualIdentity() != null && d.visualIdentity().colorPalette() != null && !d.visualIdentity().colorPalette().isEmpty()) {
                sb.append("; palette ").append(d.visualIdentity().colorPalette().stream().limit(4)
                    .map(c -> c.name() + " " + c.hex()).collect(Collectors.joining(", ")));
            }
            if (d.logo() != null && d.logo().conceptDescription() != null) {
                String concept = d.logo().conceptDescription();
                sb.append("; logo: ").append(concept.length() > 200 ? concept.substring(0, 200) + "…" : concept);
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    /** The chosen direction's output, or empty while the engagement has no chosen direction. */
    private Optional<DirectionOutput> chosenDirection(Engagement e) {
        if (e.getResultsJson() == null || e.getResultsJson().isBlank() || e.getChosenDirection() == null) {
            return Optional.empty();
        }
        EngagementResults results;
        try {
            results = objectMapper.readValue(e.getResultsJson(), EngagementResults.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Could not parse results for engagement: " + e.getId(), ex);
        }
        return results.directions().stream()
            .filter(d -> d.direction().equalsIgnoreCase(e.getChosenDirection()))
            .findFirst();
    }

    /**
     * A subject for a client whose engagement is still in flight: the playbook is written, the
     * directions are not chosen, and there is no specialist output to describe yet.
     *
     * <p>Worth having rather than failing. The discovery context — their Purpose Playbook — is the
     * substance of what the consultant needs, and it exists from the moment discovery finishes.
     * What is missing is a chosen identity, so the name is taken from the derived briefs if they
     * exist and otherwise said to be unestablished, never guessed: this string is read out to the
     * client as their brand's name.
     */
    private ConsultantSubject beforeADirectionIsChosen(Engagement e) {
        DirectionBrief.BrandContext brand = firstBriefBrand(e).orElse(null);
        return new ConsultantSubject(
            ENGAGEMENT_PREFIX + e.getId(),
            brand == null || brand.name() == null || brand.name().isBlank()
                ? "(no brand name established yet)" : brand.name(),
            brand == null ? null : brand.industry(),
            brand == null ? null : brand.targetAudience(),
            buildDiscoveryContext(e)
        );
    }

    private Optional<DirectionBrief.BrandContext> firstBriefBrand(Engagement e) {
        if (e.getBriefsJson() == null || e.getBriefsJson().isBlank()) {
            return Optional.empty();
        }
        try {
            List<DirectionBrief> briefs = objectMapper.readValue(
                e.getBriefsJson(), new TypeReference<List<DirectionBrief>>() {});
            return briefs.isEmpty() ? Optional.empty() : Optional.ofNullable(briefs.get(0).brand());
        } catch (Exception ex) {
            // The briefs are only being read here for a display name; an unreadable one is not a
            // reason to deny the client a consultant that has their playbook.
            return Optional.empty();
        }
    }

    /**
     * What the client said in discovery, settled rather than raw where possible.
     *
     * <p>The playbook wins over the transcript whenever the engagement has one. They are not two
     * renderings of the same material: the transcript is 131 unreconciled answers, including every
     * contradiction the client gave and every question they clicked past, and a consultant reading
     * it has to re-derive the client's position on the fly, differently each turn. The playbook is
     * that derivation, done once and agreed, with a confidence map saying which parts are thin.
     * Reading the transcript instead would reintroduce exactly the unresolved material the playbook
     * exists to settle — and it is the bigger of the two.
     *
     * <p>The transcript remains the fallback for engagements that ran before the instrument
     * existed, where it is the only record of what the client said.
     */
    private String buildDiscoveryContext(Engagement e) {
        return playbookContext.forEngagement(e.getId())
            .map(playbook -> playbookContext.render(playbook, "This client's Purpose Playbook"))
            .orElseGet(() -> buildQuestionnaireContext(e));
    }

    /** The client's raw intake answers — the legacy path, for engagements with no playbook. */
    private String buildQuestionnaireContext(Engagement e) {
        if (e.getQuestionnaireResponseId() == null) return "";
        QuestionnaireResponse response = questionnaireResponseRepo.findById(e.getQuestionnaireResponseId()).orElse(null);
        if (response == null) return "";

        List<QuestionnaireQuestion> questions =
            questionnaireQuestionRepo.findByQuestionnaireIdOrderByOrderIndexAsc(response.getQuestionnaireId());
        Map<String, String> answerByQuestion = questionnaireAnswerRepo
            .findByResponseIdOrderByCreatedAtAsc(response.getId()).stream()
            .collect(Collectors.toMap(QuestionnaireAnswer::getQuestionId, a -> cleanAnswerValue(a.getValueJson())));

        var sb = new StringBuilder("## Original intake questionnaire\n");
        for (QuestionnaireQuestion q : questions) {
            sb.append("Q: ").append(q.getPrompt()).append("\n")
              .append("A: ").append(answerByQuestion.getOrDefault(q.getId(), "(no answer)")).append("\n\n");
        }
        return sb.toString();
    }

    private String cleanAnswerValue(String valueJson) {
        if (valueJson == null) return "(no answer)";
        try {
            JsonNode node = objectMapper.readTree(valueJson);
            if (node.isTextual()) return node.asText();
            if (node.isArray()) {
                List<String> items = new java.util.ArrayList<>();
                for (JsonNode item : node) items.add(item.asText());
                return String.join(", ", items);
            }
            if (node.isNumber()) return node.asText();
            if (node.has("blobPath")) return "(uploaded image)";
            return node.toString();
        } catch (Exception ex) {
            return valueJson;
        }
    }

    private String buildBrief(DirectionOutput dir) {
        var sb = new StringBuilder();

        DirectionBrief brief = dir.brief();
        DirectionBrief.BrandFoundation foundation = brief.foundation();
        DirectionBrief.BrandContext brand = brief.brand();

        sb.append("## Brand foundation (derived from the questionnaire)\n");
        if (brand.coreOffer() != null) sb.append("Core offer: ").append(brand.coreOffer()).append("\n");
        if (foundation != null) {
            if (foundation.differentiator() != null) sb.append("Differentiator: ").append(foundation.differentiator()).append("\n");
            if (foundation.targetAudiencePersona() != null) sb.append("Target audience persona: ").append(foundation.targetAudiencePersona()).append("\n");
            if (foundation.corePositioning() != null) sb.append("Core positioning: ").append(foundation.corePositioning()).append("\n");
            if (foundation.toneSpectrum() != null) sb.append("Tone spectrum: ").append(foundation.toneSpectrum()).append("\n");
        }
        if (brand.personality() != null && !brand.personality().isEmpty()) {
            sb.append("Personality traits: ").append(String.join(", ", brand.personality())).append("\n");
        }
        if (brand.tone() != null) sb.append("Tone: ").append(brand.tone()).append("\n");

        sb.append("\n## Chosen creative direction: ").append(brief.direction()).append("\n");
        if (brief.additionalContext() != null && !brief.additionalContext().isBlank()) {
            sb.append("Strategic rationale: ").append(brief.additionalContext()).append("\n");
        }

        sb.append("\n## Specialist agent output\n");
        var copy = dir.copy();
        var visual = dir.visualIdentity();
        var logo = dir.logo();
        var playbook = dir.playbook();
        var brandBook = dir.brandBook();

        if (copy != null) {
            sb.append("Tagline: ").append(copy.tagline()).append("\n");
            sb.append("Mission: ").append(copy.missionStatement()).append("\n");
            sb.append("Brand story: ").append(copy.brandStory()).append("\n");
            sb.append("Elevator pitch: ").append(copy.elevatorPitch()).append("\n");
            if (copy.toneGuide() != null && copy.toneGuide().principles() != null && !copy.toneGuide().principles().isEmpty()) {
                sb.append("Tone principles: ").append(String.join(", ", copy.toneGuide().principles())).append("\n");
            }
            appendNames(sb, copy.names(), ai.genesisbrands.agent.core.BrandNames.tradingName(brand.name()));
        }
        if (visual != null) {
            if (visual.colorPalette() != null && !visual.colorPalette().isEmpty()) {
                sb.append("Color palette: ").append(visual.colorPalette().stream()
                    .map(c -> c.name() + " (" + c.hex() + ", " + c.role() + ")")
                    .collect(Collectors.joining(", "))).append("\n");
            }
            if (visual.typography() != null) {
                sb.append("Typography: headline ").append(visual.typography().headlineFont())
                    .append(", body ").append(visual.typography().bodyFont()).append("\n");
            }
        }
        if (logo != null) {
            sb.append("Logo concept: ").append(logo.conceptDescription()).append("\n");
        }
        if (playbook != null) {
            sb.append("Strategic summary: ").append(playbook.strategicSummary()).append("\n");
        }
        if (brandBook != null && brandBook.welcomeNote() != null) {
            sb.append("Brand book welcome note: ").append(brandBook.welcomeNote()).append("\n");
        }
        return sb.toString();
    }

    @Override
    public List<ConsultantSubjectSummary> list() {
        return brandRepo.findAll().stream()
            .map(b -> new ConsultantSubjectSummary(b.getId(), b.getName(), b.getUpdatedAt()))
            .toList();
    }

    @Override
    public ConsultantSubjectSummary create(String name, String industry, String audience, String brief) {
        Brand brand = new Brand();
        brand.setId(UUID.randomUUID().toString());
        brand.setName(name);
        brand.setIndustry(industry);
        brand.setAudience(audience);
        brand.setBrief(brief);
        brand = brandRepo.save(brand);
        return new ConsultantSubjectSummary(brand.getId(), brand.getName(), brand.getUpdatedAt());
    }

    @Override
    public void delete(String subjectId) {
        brandRepo.deleteById(subjectId);
    }
}
