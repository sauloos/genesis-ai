package ai.genesisbrands.service;

import ai.genesisbrands.agent.brandbook.BrandBookAgent;
import ai.genesisbrands.agent.brandbook.BrandBookInput;
import ai.genesisbrands.agent.brandbook.BrandBookOutput;
import ai.genesisbrands.agent.brandbook.BrandBookRefinementLoop;
import ai.genesisbrands.agent.brandbook.BrandBookTemplateRenderer;
import ai.genesisbrands.agent.copy.CopyAgent;
import ai.genesisbrands.agent.copy.CopyOutput;
import ai.genesisbrands.agent.copy.CopyRefinementLoop;
import ai.genesisbrands.agent.core.DirectionBrief;
import ai.genesisbrands.agent.core.RefinementLoop;
import ai.genesisbrands.agent.logo.AdoptedLogos;
import ai.genesisbrands.agent.logo.ImageTypes;
import ai.genesisbrands.agent.logo.LogoAgent;
import ai.genesisbrands.agent.logo.LogoExportService;
import ai.genesisbrands.agent.logo.LogoFamily;
import ai.genesisbrands.agent.logo.LogoOutput;
import ai.genesisbrands.agent.logo.LogoRefinementLoop;
import ai.genesisbrands.agent.playbook.PlaybookAgent;
import ai.genesisbrands.agent.playbook.PlaybookInput;
import ai.genesisbrands.agent.playbook.PlaybookOutput;
import ai.genesisbrands.agent.playbook.PlaybookRefinementLoop;
import ai.genesisbrands.agent.purposeplaybook.PurposePlaybookInput;
import ai.genesisbrands.agent.purposeplaybook.PurposePlaybookInputFactory;
import ai.genesisbrands.agent.purposeplaybook.PurposePlaybookOutput;
import ai.genesisbrands.agent.purposeplaybook.PurposePlaybookRefinementLoop;
import ai.genesisbrands.agent.visualidentity.VisualIdentityAgent;
import ai.genesisbrands.agent.visualidentity.VisualIdentityOutput;
import ai.genesisbrands.agent.visualidentity.VisualIdentityRefinementLoop;
import ai.genesisbrands.usage.UsageContext;
import ai.genesisbrands.usage.UsageScope;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.QuestionnaireAnswer;
import ai.genesisbrands.model.QuestionnaireQuestion;
import ai.genesisbrands.repository.ClientUserRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.repository.QuestionnaireAnswerRepository;
import ai.genesisbrands.repository.QuestionnaireQuestionRepository;
import ai.genesisbrands.repository.QuestionnaireResponseRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EngagementOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(EngagementOrchestratorService.class);

    private final EngagementRepository engagementRepo;
    private final ClientUserRepository clientUserRepo;
    private final EngagementEmailService emailService;
    private final QuestionnaireResponseRepository responseRepo;
    private final QuestionnaireQuestionRepository questionRepo;
    private final QuestionnaireAnswerRepository answerRepo;
    private final BriefDerivationService briefDerivation;
    private final PurposePlaybookInputFactory purposePlaybookInputs;
    private final PurposePlaybookRefinementLoop purposePlaybookLoop;
    private final PurposePlaybookBriefDerivation purposePlaybookBriefs;
    private final EngagementPlaybookLayer2Ingest playbookIngest;
    private final CopyAgent copyAgent;
    private final CopyRefinementLoop copyLoop;
    private final VisualIdentityAgent visualAgent;
    private final VisualIdentityRefinementLoop visualLoop;
    private final LogoAgent logoAgent;
    private final AdoptedLogos adoptedLogos;

    /** DALLE (the configured gpt-image model) or IDEOGRAM. */
    @org.springframework.beans.factory.annotation.Value("${genesis.logo.default-method:DALLE}")
    private String logoMethodName = "DALLE";
    /** The direction suggested when nothing else decides it; blank turns suggesting off. */
    @org.springframework.beans.factory.annotation.Value("${genesis.brands.directions.suggested:evolved}")
    private String suggestedDirection = "evolved";
    private final LogoRefinementLoop logoLoop;
    private final PlaybookAgent playbookAgent;
    private final PlaybookRefinementLoop playbookLoop;
    private final BrandBookAgent brandBookAgent;
    private final BrandBookRefinementLoop brandBookLoop;
    private final BrandBookTemplateRenderer pdfRenderer;
    private final PhotoSourcingService photoSourcingService;
    private final LogoExportService logoExportService;
    private final BlobStorageService blobStorageService;
    private final ObjectMapper objectMapper;
    private final StarterKitDelivery starterKits;
    private final EngagementHeartbeat heartbeat;
    private final EngagementFailureHandler failureHandler;

    @Async
    public void runEngagement(String engagementId) {
        Engagement engagement = engagementRepo.findById(engagementId)
            .orElseThrow(() -> new RuntimeException("Engagement not found: " + engagementId));
        Qa qa = loadQa(engagement);
        runEngagementCore(engagement, qa.questions(), qa.answers());
    }

    /** Same pipeline as {@link #runEngagement(String)}, for callers that already have the Q&A in hand (e.g. a PageFlow's captured answers) instead of a QuestionnaireResponse to load. */
    @Async
    public void runEngagementWithAnswers(String engagementId, List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers) {
        Engagement engagement = engagementRepo.findById(engagementId)
            .orElseThrow(() -> new RuntimeException("Engagement not found: " + engagementId));

        runEngagementCore(engagement, questions, answers);
    }

    /**
     * Continues a run from what it already saved (playbook, briefs, finished directions). Used by the
     * dead-run sweeper and the admin resume; the Q&A is reloaded from where the engagement kept it.
     */
    @Async
    public void resume(String engagementId) {
        Engagement engagement = engagementRepo.findById(engagementId)
            .orElseThrow(() -> new RuntimeException("Engagement not found: " + engagementId));
        Qa qa = loadQa(engagement);
        runEngagementCore(engagement, qa.questions(), qa.answers());
    }

    record Qa(List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers) {}

    /** The client's Q&A: the engagement's own response, or the flow response it recorded for resuming. */
    private Qa loadQa(Engagement engagement) {
        String responseId = engagement.getQuestionnaireResponseId();
        if (responseId != null && !responseId.isBlank()) {
            var response = responseRepo.findById(responseId).orElseThrow();
            return new Qa(questionRepo.findByQuestionnaireIdOrderByOrderIndexAsc(response.getQuestionnaireId()),
                answerRepo.findByResponseIdOrderByCreatedAtAsc(responseId));
        }
        String resumeResponse = engagement.getResumeResponseId();
        String resumeQuestionnaire = engagement.getResumeQuestionnaireId();
        if (resumeResponse != null && resumeQuestionnaire != null) {
            List<QuestionnaireAnswer> answers = answerRepo.findByResponseIdOrderByCreatedAtAsc(resumeResponse);
            return new Qa(QuestionnaireSignals.active(
                questionRepo.findByQuestionnaireIdOrderByOrderIndexAsc(resumeQuestionnaire), answers), answers);
        }
        log.warn("Engagement {} has no stored answers to resume from; continuing without them", engagement.getId());
        return new Qa(List.of(), List.of());
    }

    /** Meters the whole pipeline under one run id (the engagement), so its cost can be read back per engagement and client. */
    private void runEngagementCore(Engagement engagement, List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers) {
        UsageContext.runWith(UsageScope.of(engagement.getClientUserId(), null, "engagement", engagement.getId()),
            () -> runEngagementPipeline(engagement, questions, answers));
    }

    private void runEngagementPipeline(Engagement engagement, List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers) {
        String engagementId = engagement.getId();
        heartbeat.register(engagementId);
        try {
            Engagement current = engagement;
            while (true) {
                String error = attemptPipeline(current, questions, answers);
                if (error == null) return;
                if (failureHandler.onFailure(engagementId, error) != EngagementFailureHandler.Decision.RETRY) return;
                // Resume from what the failed attempt saved: reload the row, keep the finished steps.
                current = engagementRepo.findById(engagementId).orElse(current);
            }
        } finally {
            heartbeat.unregister(engagementId);
        }
    }

    /** One pass over the pipeline, skipping what an earlier pass saved. Null on success, else the failure text. */
    private String attemptPipeline(Engagement engagement, List<QuestionnaireQuestion> questions, List<QuestionnaireAnswer> answers) {
        String[] failure = {null};
        EngagementProgressTracker tracker = new EngagementProgressTracker(
            engagement, engagementRepo, objectMapper, java.time.Clock.systemUTC());
        RefinementLoop.listening(tracker, () -> failure[0] = pipelinePass(engagement, questions, answers, tracker));
        return failure[0];
    }

    private String pipelinePass(Engagement engagement, List<QuestionnaireQuestion> questions,
                                List<QuestionnaireAnswer> answers, EngagementProgressTracker tracker) {
        String engagementId = engagement.getId();

        engagement.setStatus(Engagement.Status.RUNNING);
        engagement.setUpdatedAt(Instant.now());
        saveEngagement(engagement);

        try {
            // Write this engagement's Purpose Playbook, then derive the three directions from it.
            // Null when the questionnaire carries no Layer 1 signal keys - see derivePlaybook.
            // A resumed run that already saved its playbook or briefs does not write it again.
            if (engagement.getBriefsJson() == null && engagement.getPurposePlaybookJson() == null) {
                tracker.begin(S.UNDERSTAND, null, "Understanding your brand", "Writing draft 1");
                PurposePlaybookOutput playbook = derivePlaybook(engagement, questions, answers);
                if (playbook != null) {
                    // Stored before the briefs, on its own save. This document costs ten minutes of
                    // model time and is the client's permanent context; losing it to a failure in the
                    // derivation that follows would be the expensive half of the engagement thrown
                    // away for the cheap half's bug.
                    engagement.setPurposePlaybookJson(objectMapper.writeValueAsString(playbook));
                    saveEngagement(engagement);
                }
                tracker.done(S.UNDERSTAND, null, null);
            }

            List<DirectionBrief> briefs;
            if (engagement.getBriefsJson() != null) {
                briefs = objectMapper.readValue(engagement.getBriefsJson(),
                    new com.fasterxml.jackson.core.type.TypeReference<List<DirectionBrief>>() {});
            } else {
                tracker.begin(S.BRIEFS, null, "Shaping your three directions", null);
                PurposePlaybookOutput saved = engagement.getPurposePlaybookJson() == null ? null
                    : objectMapper.readValue(engagement.getPurposePlaybookJson(), PurposePlaybookOutput.class);
                briefs = saved != null
                    ? purposePlaybookBriefs.derive(engagementId, saved)
                    : briefDerivation.derive(engagementId, questions, answers);
                engagement.setBriefsJson(objectMapper.writeValueAsString(briefs));
                saveEngagement(engagement);
                tracker.done(S.BRIEFS, null, null);
            }

            // What the client chose to do with their current logo, after reading our assessment
            // of it (the logoAssessment widget). Empty when they have none or chose a fresh start.
            Optional<ClientLogoPlan> logoPlan = ClientLogoPlan.from(
                QuestionnaireSignals.collect(questions, answers), objectMapper);
            logoPlan.ifPresent(p -> log.info("Engagement {}: the client chose to {} their current logo ({}/100, {})",
                engagementId, p.decision(), p.assessment().score(), p.assessment().verdict()));

            suggestDirection(engagement, briefs, logoPlan.map(ClientLogoPlan::decision).orElse(null));

            // Directions already built by an earlier pass are kept.
            java.util.Map<String, DirectionOutput> built = readPartial(engagement);
            for (DirectionBrief brief : briefs) {
                declareDirectionSteps(tracker, brief.direction().name());
            }
            tracker.expect(S.PHOTOS, null, "Choosing your photos");
            tracker.expect(S.PDFS, null, "Putting your brand books together");

            // Run pipeline for each direction
            List<DirectionOutput> directionOutputs = new ArrayList<>();
            for (DirectionBrief brief : briefs) {
                String name = brief.direction().name();
                DirectionOutput out = built.get(name);
                if (out == null) {
                    out = runDirection(brief, engagement.isEvalMode(), logoPlan, tracker);
                    built.put(name, out);
                    engagement.setPartialDirectionsJson(objectMapper.writeValueAsString(built));
                    saveEngagement(engagement);
                }
                directionOutputs.add(out);
            }

            // Source each direction's photos with its own image keywords; PhotoSourcingService
            // keeps the three sets apart. Non-fatal: a missing Unsplash key or network error
            // just leaves photo slots empty (the template falls back to the primary colour).
            tracker.begin(S.PHOTOS, null, "Choosing your photos", null);
            for (DirectionOutput dir : directionOutputs) {
                try {
                    photoSourcingService.fetchAndStore(engagementId, dir.brief().direction().name(),
                        dir.visualIdentity() != null ? dir.visualIdentity().imageKeywords() : null);
                } catch (Exception e) {
                    log.warn("Photo sourcing failed for engagement {} {} (non-fatal): {}",
                        engagementId, dir.brief().direction(), e.getMessage());
                }
            }
            tracker.done(S.PHOTOS, null, null);

            // Render screen PDF and export logo ZIP for each direction.
            // Both are non-fatal: agent outputs are the primary record; derived assets
            // are best-effort and stored separately in blob.
            tracker.begin(S.PDFS, null, "Putting your brand books together", null);
            List<DirectionOutput> finalized = new ArrayList<>();
            for (DirectionOutput dir : directionOutputs) {
                String pdfBlobPath     = renderAndStorePdf(dir);
                finalized.add(dir.withPdfBlobPath(pdfBlobPath).withLogoPackage(exportLogoPackage(dir)));
            }
            tracker.done(S.PDFS, null, null);

            EngagementResults results = new EngagementResults(finalized);
            engagement.setResultsJson(objectMapper.writeValueAsString(results));
            engagement.setPartialDirectionsJson(null);
            engagement.setStatus(Engagement.Status.DONE);
            engagement.setUpdatedAt(Instant.now());
            saveEngagement(engagement);

            log.info("Engagement {} completed successfully", engagementId);
            notifyDirectionsReady(engagement);

            // Starter kit, when the package is already paid. Never throws; the payment path covers the other order.
            starterKits.deliverForClient(engagement.getClientUserId());

            // Layer 2 ingestion on completion, as the architecture has always specified. Last and
            // non-fatal by design: the engagement is already saved as DONE, and project memory for
            // future clients is not worth marking this client's finished work as failed for.
            playbookIngest.ingest(engagement);
            return null;
        } catch (Exception e) {
            log.error("Engagement {} failed: {}", engagementId, e.getMessage(), e);
            tracker.failActive();
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
    }

    private static final class S {
        static final String UNDERSTAND = EngagementProgressTracker.Steps.UNDERSTAND;
        static final String BRIEFS = EngagementProgressTracker.Steps.BRIEFS;
        static final String PHOTOS = EngagementProgressTracker.Steps.PHOTOS;
        static final String PDFS = EngagementProgressTracker.Steps.PDFS;
    }

    /** The per-direction steps, declared up front so the client sees the whole grid from the start. */
    private static void declareDirectionSteps(EngagementProgressTracker t, String direction) {
        t.expect(EngagementProgressTracker.Steps.WORDS, direction, "Words");
        t.expect(EngagementProgressTracker.Steps.VISUAL, direction, "Colours and type");
        t.expect(EngagementProgressTracker.Steps.LOGO, direction, "Logo");
        t.expect(EngagementProgressTracker.Steps.PLAYBOOK, direction, "Strategy notes");
        t.expect(EngagementProgressTracker.Steps.BOOK, direction, "Brand book");
    }

    private java.util.Map<String, DirectionOutput> readPartial(Engagement engagement) {
        java.util.Map<String, DirectionOutput> out = new java.util.LinkedHashMap<>();
        if (engagement.getPartialDirectionsJson() == null) return out;
        try {
            out.putAll(objectMapper.readValue(engagement.getPartialDirectionsJson(),
                new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, DirectionOutput>>() {}));
        } catch (Exception e) {
            log.warn("Engagement {}: saved directions unreadable ({}); rebuilding them", engagement.getId(), e.getMessage());
        }
        return out;
    }

    /**
     * Sends the directions-ready email. Prefers the email address already denormalised onto the
     * Engagement (admin-created engagements have it); falls back to a ClientUser lookup for
     * PageFlow engagements that only carry a clientUserId. Non-fatal: a lookup miss or a mail
     * failure must not affect the engagement record or Layer 2 ingestion.
     */
    private void notifyDirectionsReady(Engagement engagement) {
        String email = engagement.getClientEmail();
        String name = engagement.getClientName();
        if ((email == null || email.isBlank()) && engagement.getClientUserId() != null) {
            Optional<ClientUser> user = clientUserRepo.findById(engagement.getClientUserId());
            if (user.isPresent()) {
                email = user.get().getEmail();
                name = user.get().getName();
            }
        }
        String tagline = null;
        String taglineDirection = null;
        try {
            java.util.Map<String, String> taglines = new java.util.LinkedHashMap<>();
            if (engagement.getResultsJson() != null) {
                EngagementResults results = objectMapper.readValue(engagement.getResultsJson(), EngagementResults.class);
                for (DirectionOutput d : results.directions()) {
                    if (d.copy() != null) taglines.put(d.direction(), d.copy().tagline());
                }
            }
            var picked = ClientJourneyEmails.pickTagline(taglines);
            if (picked != null) {
                taglineDirection = picked.getKey();
                tagline = picked.getValue();
            }
        } catch (Exception e) {
            log.debug("Engagement {}: no tagline for the directions-ready email ({})", engagement.getId(), e.getMessage());
        }
        emailService.sendDirectionsReady(email, name, engagement.getId(), tagline, taglineDirection);
    }

    /**
     * This engagement's Purpose Playbook, or null when the questionnaire cannot produce one.
     *
     * <p>The test is whether the questions carry Layer 1 signal keys, and it is not a convenience.
     * Signal keys are the contract between the questionnaire, the reasoning modules and the
     * playbook: a questionnaire without them hands the agent answers under no name any module
     * recognises, and the agent would write a fluent, fully-sourced document about nothing. Every
     * engagement taken before the Purpose Playbook instrument existed is in exactly that position,
     * so those keep the legacy question-and-answer derivation, which is what they were built on.
     *
     * <p>Which question set is read depends on where the answers came from. An engagement with a
     * stored response is read through the factory, which resolves the <em>active</em> questions —
     * the ones a condition actually let through — because a question gated away was never asked
     * and must not be reported as skipped. A PageFlow engagement has no stored response on the
     * engagement (see {@link PageFlowEngagementAdapter}) and arrives with its questions already
     * resolved to the asked set, which each widget's {@code FlowAnswerSource} is responsible for
     * — {@code QuestionnaireAnswerSource} applies the same condition evaluation there.
     */
    private PurposePlaybookOutput derivePlaybook(Engagement engagement,
                                                 List<QuestionnaireQuestion> questions,
                                                 List<QuestionnaireAnswer> answers) {
        String engagementId = engagement.getId();
        String responseId = engagement.getQuestionnaireResponseId();

        PurposePlaybookInput input = responseId != null && !responseId.isBlank()
            ? purposePlaybookInputs.forResponse(responseId, engagementId, null, null)
            : purposePlaybookInputs.from(engagementId, questions, answers, null, null);

        if (input.expectedSignals().isEmpty()) {
            log.info("Engagement {} ran on a questionnaire with no Layer 1 signal keys — deriving "
                + "briefs from the raw answers instead of a Purpose Playbook", engagementId);
            return null;
        }

        log.info("Writing the Purpose Playbook for engagement {} ({} signals answered of {} asked)",
            engagementId, input.signals().size(), input.expectedSignals().size());
        var result = purposePlaybookLoop.run(input);
        PurposePlaybookOutput playbook = result.output();
        log.info("Purpose Playbook for engagement {}: {} sections, accepted on iteration {}",
            engagementId, playbook.sections().size(), playbook.iteration());
        return playbook;
    }

    /**
     * The pipeline holds one in-memory {@code Engagement} for its whole (multi-minute) async run,
     * but the client can concurrently claim it or request payment via separate requests. A plain
     * save() here would silently overwrite those with the stale values this object was loaded
     * with, so every save re-syncs the client-owned fields from the current DB row first.
     */
    /** Writes the suggested direction and its reason once, from output already produced. Never fails a run. */
    private void suggestDirection(Engagement engagement, List<DirectionBrief> briefs, String logoDecision) {
        try {
            if (engagement.getSuggestedDirection() != null && !engagement.getSuggestedDirection().isBlank()) return;
            DirectionSuggestion.suggest(briefs, logoDecision, suggestedDirection).ifPresent(r -> {
                engagement.setSuggestedDirection(r.direction());
                engagement.setSuggestionReason(r.reason());
                saveEngagement(engagement);
            });
        } catch (RuntimeException e) {
            log.warn("Engagement {}: could not record a suggested direction ({})", engagement.getId(), e.getMessage());
        }
    }

    private void saveEngagement(Engagement engagement) {
        engagementRepo.findById(engagement.getId()).ifPresent(current -> {
            engagement.setClientUserId(current.getClientUserId());
            engagement.setClientEmail(current.getClientEmail());
            engagement.setClientName(current.getClientName());
            engagement.setPaymentStatus(current.getPaymentStatus());
            engagement.setPaidAt(current.getPaidAt());
        });
        engagementRepo.save(engagement);
    }

    private DirectionOutput runDirection(DirectionBrief derived, boolean evalMode, Optional<ClientLogoPlan> logoPlan,
                                         EngagementProgressTracker tracker) {
        String dirName = derived.direction().name();
        DirectionBrief brief = logoPlan.map(p -> p.brief(derived)).orElse(derived);
        log.info("Running {} direction for engagement {}", brief.direction(), brief.engagementId());

        tracker.begin(EngagementProgressTracker.Steps.WORDS, dirName, "Words", null);
        CopyOutput copy = evalMode
            ? copyLoop.run(brief).output()
            : copyAgent.execute(brief);
        tracker.done(EngagementProgressTracker.Steps.WORDS, dirName, null);

        tracker.begin(EngagementProgressTracker.Steps.VISUAL, dirName, "Colours and type", null);
        VisualIdentityOutput visual = evalMode
            ? visualLoop.run(brief).output()
            : visualAgent.execute(brief);
        tracker.done(EngagementProgressTracker.Steps.VISUAL, dirName, null);

        LogoOutput.Method logoMethod = LogoOutput.Method.valueOf(logoMethodName.trim().toUpperCase());
        var identity = LogoIdentities.from(visual);
        tracker.begin(EngagementProgressTracker.Steps.LOGO, dirName, "Logo", "Attempt 1");
        LogoOutput logo = logoPlan.filter(p -> p.keepsLogoFor(brief.direction()))
            .flatMap(p -> keptLogo(brief, p))
            .orElseGet(() -> evalMode
                ? logoLoop.run(brief, logoMethod, identity).output()
                : logoAgent.execute(brief, logoMethod, identity));

        tracker.done(EngagementProgressTracker.Steps.LOGO, dirName, null);

        tracker.begin(EngagementProgressTracker.Steps.PLAYBOOK, dirName, "Strategy notes", null);
        PlaybookInput playbookIn = new PlaybookInput(brief, copy, visual, logo);
        PlaybookOutput playbook = evalMode
            ? playbookLoop.run(playbookIn).output()
            : playbookAgent.execute(playbookIn);
        tracker.done(EngagementProgressTracker.Steps.PLAYBOOK, dirName, null);

        tracker.begin(EngagementProgressTracker.Steps.BOOK, dirName, "Brand book", null);
        BrandBookInput bbIn = new BrandBookInput(brief, playbook, copy, visual, logo);
        BrandBookOutput brandBook = evalMode
            ? brandBookLoop.run(bbIn).output()
            : brandBookAgent.execute(bbIn);
        tracker.done(EngagementProgressTracker.Steps.BOOK, dirName, null);

        return new DirectionOutput(brief.direction().name(), brief, copy, visual, logo, playbook, brandBook, null, null);
    }

    /**
     * The client's own logo as this direction's logo. Empty, so the direction gets a designed logo
     * instead, when the file cannot be read as an image; the brief already carries the assessment.
     */
    private Optional<LogoOutput> keptLogo(DirectionBrief brief, ClientLogoPlan plan) {
        try {
            byte[] png = asPng(blobStorageService.download(plan.logoBlobPath()));
            return Optional.of(adoptedLogos.clientLogo(
                brief.engagementId(), brief.direction().name(), png, plan.assessment()));
        } catch (Exception e) {
            log.warn("Could not use the client's own logo for the {} direction of engagement {} ({}); "
                + "designing one from the assessment instead", brief.direction(), brief.engagementId(), e.getMessage());
            return Optional.empty();
        }
    }

    /** The image as a PNG, converting a JPEG or GIF; a PNG is returned untouched. */
    static byte[] asPng(byte[] image) throws IOException {
        if ("image/png".equals(ImageTypes.sniff(image))) return image;
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(image));
        if (img == null) throw new IOException("not an image this server can read");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private LogoExportService.Package exportLogoPackage(DirectionOutput dir) {
        VisualIdentityOutput visual = dir.visualIdentity();
        String primaryHex = visual.colorPalette() != null && !visual.colorPalette().isEmpty()
            ? visual.colorPalette().get(0).hex()
            : "#000000";
        return logoExportService.export(dir.brief().engagementId(), dir.direction(), dir.logo(), primaryHex,
            LogoFamilyInputs.of(dir, LogoFamilyInputs.primaryFor(null, true)), UUID.randomUUID().toString());
    }

    private String renderAndStorePdf(DirectionOutput dir) {
        try {
            BrandBookInput input = new BrandBookInput(
                dir.brief(), dir.playbook(), dir.copy(), dir.visualIdentity(), dir.logo());
            byte[] pdf = pdfRenderer.render(input, dir.brandBook());
            String blobPath = "assets/brand-books/%s/%s-%s.pdf".formatted(
                dir.brief().engagementId(), dir.direction().toLowerCase(), UUID.randomUUID());
            blobStorageService.upload(blobPath, pdf);
            log.info("Brand book PDF stored at {} for engagement {}",
                blobPath, dir.brief().engagementId());
            return blobPath;
        } catch (Exception e) {
            log.warn("PDF render failed for {} direction of engagement {} (non-fatal): {}",
                dir.direction(), dir.brief().engagementId(), e.getMessage());
            return null;
        }
    }

    public record EngagementResults(List<DirectionOutput> directions) {
        public EngagementResults withoutDeliverablePaths() {
            return directions == null ? this
                : new EngagementResults(directions.stream().map(DirectionOutput::withoutDeliverablePaths).toList());
        }
    }

    public record DirectionOutput(
        String direction,
        DirectionBrief brief,
        CopyOutput copy,
        VisualIdentityOutput visualIdentity,
        LogoOutput logo,
        PlaybookOutput playbook,
        BrandBookOutput brandBook,
        String pdfBlobPath,
        String logoZipBlobPath,
        LogoFamily logoFamily
    ) {
        /** Without a logo family (every direction made before families existed). */
        public DirectionOutput(String direction, DirectionBrief brief, CopyOutput copy, VisualIdentityOutput visualIdentity,
                               LogoOutput logo, PlaybookOutput playbook, BrandBookOutput brandBook, String pdfBlobPath,
                               String logoZipBlobPath) {
            this(direction, brief, copy, visualIdentity, logo, playbook, brandBook, pdfBlobPath, logoZipBlobPath, null);
        }
        DirectionOutput withPdfBlobPath(String path) {
            return new DirectionOutput(direction, brief, copy, visualIdentity, logo, playbook, brandBook, path, logoZipBlobPath, logoFamily);
        }
        /** The view an unpaid viewer gets: no storage paths to the paid PDF, logo package or logo family. */
        public DirectionOutput withoutDeliverablePaths() {
            return new DirectionOutput(direction, brief, copy, visualIdentity, logo, playbook, brandBook, null, null, null);
        }
        /**
         * The view a client sees of a direction they have not unlocked: the brief, copy and visual
         * identity the chooser shows, but no internal playbook, no brand book content, no storage
         * paths, and no logo image URL, SVG or family (the full-size logo is a paid file).
         */
        public DirectionOutput previewOnly() {
            LogoOutput previewLogo = logo == null ? null : new LogoOutput(logo.engagementId(), logo.method(),
                logo.conceptDescription(), logo.symbolism(), null, null, null, null, logo.iteration());
            return new DirectionOutput(direction, brief, copy, visualIdentity, previewLogo, null, null, null, null, null);
        }
        DirectionOutput withLogoZipBlobPath(String path) {
            return new DirectionOutput(direction, brief, copy, visualIdentity, logo, playbook, brandBook, pdfBlobPath, path, logoFamily);
        }
        DirectionOutput withLogoPackage(LogoExportService.Package p) {
            return new DirectionOutput(direction, brief, copy, visualIdentity, logo, playbook, brandBook, pdfBlobPath,
                p.zipBlobPath(), p.family());
        }
    }
}
