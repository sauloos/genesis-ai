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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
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
    /** How many directions are built at once; 1 builds them one after another. */
    @org.springframework.beans.factory.annotation.Value("${genesis.engagement.direction-parallelism:3}")
    private int directionParallelism = 3;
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

            // The directions run side by side, and each one goes straight on to its photos, PDF and
            // logo package when its brand book is written, instead of waiting for the others.
            List<DirectionOutput> finalized = buildDirections(engagement, briefs, built, logoPlan, tracker);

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

    /**
     * Every direction, built side by side (up to {@code genesis.engagement.direction-parallelism}
     * at once; 1 runs them one after another), each finished with its photos, PDF and logo
     * package as soon as its own brand book is written. Returned in brief order.
     * <p>
     * A direction is saved to the partial record the moment it is built, so a failed run resumes
     * without redoing it. When one direction fails the others are still allowed to finish (and
     * save) before the failure is reported: the retry that follows resumes from the saved record,
     * and must never run alongside a straggler from this pass.
     */
    private List<DirectionOutput> buildDirections(Engagement engagement, List<DirectionBrief> briefs,
                                                  java.util.Map<String, DirectionOutput> built,
                                                  Optional<ClientLogoPlan> logoPlan, EngagementProgressTracker tracker) {
        String engagementId = engagement.getId();
        int threads = Math.max(1, Math.min(directionParallelism, briefs.size()));
        ExecutorService directions = Executors.newFixedThreadPool(threads, named("engagement-" + shortId(engagementId) + "-dir"));
        // Words run beside colours-then-logo inside a direction, on their own threads so a
        // direction never waits for a free slot in the pool it is itself holding.
        ExecutorService inner = Executors.newFixedThreadPool(threads, named("engagement-" + shortId(engagementId) + "-words"));
        SharedStep photos = new SharedStep(tracker, S.PHOTOS, "Choosing your photos", briefs.size());
        SharedStep pdfs = new SharedStep(tracker, S.PDFS, "Putting your brand books together", briefs.size());
        Object photoLock = new Object();
        try {
            List<CompletableFuture<DirectionOutput>> futures = new ArrayList<>();
            for (DirectionBrief brief : briefs) {
                String name = brief.direction().name();
                futures.add(async(directions, () -> {
                    DirectionOutput out;
                    synchronized (built) { out = built.get(name); }
                    if (out == null) {
                        out = runDirection(brief, engagement.isEvalMode(), logoPlan, tracker, inner);
                        DirectionOutput done = out;
                        tracker.exclusively(() -> {
                            synchronized (built) {
                                built.put(name, done);
                                engagement.setPartialDirectionsJson(json(built));
                            }
                            saveEngagement(engagement);
                        });
                    }
                    return finishDirection(engagementId, out, photos, pdfs, photoLock);
                }));
            }
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).handle((r, e) -> null).join();
            List<DirectionOutput> out = new ArrayList<>();
            for (CompletableFuture<DirectionOutput> f : futures) out.add(join(f));
            return out;
        } finally {
            directions.shutdown();
            inner.shutdown();
        }
    }

    /**
     * Photos, then the screen PDF and the logo ZIP, for one built direction. Photos are sourced one
     * direction at a time, because PhotoSourcingService keeps the sets apart by reading the photos
     * the other directions already took. All of it is non-fatal: the agent outputs are the record,
     * and a missing Unsplash key or a failed render leaves the derived files out, not the direction.
     */
    private DirectionOutput finishDirection(String engagementId, DirectionOutput dir, SharedStep photos,
                                            SharedStep pdfs, Object photoLock) {
        photos.start();
        try {
            synchronized (photoLock) {
                photoSourcingService.fetchAndStore(engagementId, dir.brief().direction().name(),
                    dir.visualIdentity() != null ? dir.visualIdentity().imageKeywords() : null);
            }
        } catch (Exception e) {
            log.warn("Photo sourcing failed for engagement {} {} (non-fatal): {}",
                engagementId, dir.brief().direction(), e.getMessage());
        } finally {
            photos.end();
        }
        pdfs.start();
        try {
            return dir.withPdfBlobPath(renderAndStorePdf(dir)).withLogoPackage(exportLogoPackage(dir));
        } finally {
            pdfs.end();
        }
    }

    /** A shared step (photos, PDFs) that every direction passes through: active from the first in, done at the last out. */
    private static final class SharedStep {
        private final EngagementProgressTracker tracker;
        private final String key;
        private final String label;
        private boolean started;
        private int left;

        SharedStep(EngagementProgressTracker tracker, String key, String label, int count) {
            this.tracker = tracker;
            this.key = key;
            this.label = label;
            this.left = count;
        }

        synchronized void start() {
            if (started) return;
            started = true;
            tracker.begin(key, null, label, null);
        }

        synchronized void end() {
            if (--left == 0) tracker.done(key, null, null);
        }
    }

    private DirectionOutput runDirection(DirectionBrief derived, boolean evalMode, Optional<ClientLogoPlan> logoPlan,
                                         EngagementProgressTracker tracker, ExecutorService inner) {
        String dirName = derived.direction().name();
        DirectionBrief brief = logoPlan.map(p -> p.brief(derived)).orElse(derived);
        log.info("Running {} direction for engagement {}", brief.direction(), brief.engagementId());

        // The words need only the brief, and so do the colours; the logo needs only the colours.
        // So the words are written while the colours and then the logo are made.
        CompletableFuture<CopyOutput> copyF = async(inner, () -> step(tracker,
            EngagementProgressTracker.Steps.WORDS, dirName, "Words", null,
            () -> evalMode ? copyLoop.run(brief).output() : copyAgent.execute(brief)));

        VisualIdentityOutput visual;
        LogoOutput logo;
        try {
            visual = step(tracker, EngagementProgressTracker.Steps.VISUAL, dirName, "Colours and type", null,
                () -> evalMode ? visualLoop.run(brief).output() : visualAgent.execute(brief));

            LogoOutput.Method logoMethod = LogoOutput.Method.valueOf(logoMethodName.trim().toUpperCase());
            var identity = LogoIdentities.from(visual);
            logo = step(tracker, EngagementProgressTracker.Steps.LOGO, dirName, "Logo", "Attempt 1",
                () -> logoPlan.filter(p -> p.keepsLogoFor(brief.direction()))
                    .flatMap(p -> keptLogo(brief, p))
                    .orElseGet(() -> evalMode
                        ? logoLoop.run(brief, logoMethod, identity).output()
                        : logoAgent.execute(brief, logoMethod, identity)));
        } catch (RuntimeException | Error e) {
            copyF.handle((r, x) -> null).join(); // never leave the words running past a failed direction
            throw e;
        }
        CopyOutput copy = join(copyF);

        PlaybookInput playbookIn = new PlaybookInput(brief, copy, visual, logo);
        PlaybookOutput playbook = step(tracker, EngagementProgressTracker.Steps.PLAYBOOK, dirName, "Strategy notes", null,
            () -> evalMode ? playbookLoop.run(playbookIn).output() : playbookAgent.execute(playbookIn));

        BrandBookInput bbIn = new BrandBookInput(brief, playbook, copy, visual, logo);
        BrandBookOutput brandBook = step(tracker, EngagementProgressTracker.Steps.BOOK, dirName, "Brand book", null,
            () -> evalMode ? brandBookLoop.run(bbIn).output() : brandBookAgent.execute(bbIn));

        return new DirectionOutput(brief.direction().name(), brief, copy, visual, logo, playbook, brandBook, null, null);
    }

    /** One step: marked active, its evaluator rounds written onto it alone, then marked done. */
    private static <T> T step(EngagementProgressTracker tracker, String key, String group, String label,
                              String detail, java.util.function.Supplier<T> work) {
        tracker.begin(key, group, label, detail);
        List<T> out = new ArrayList<>(1);
        RefinementLoop.listening(tracker.forStep(key, group), () -> out.add(work.get()));
        tracker.done(key, group, null);
        return out.get(0);
    }

    /** Runs {@code work} on {@code pool} metered under the caller's usage scope (engagement and client). */
    private static <T> CompletableFuture<T> async(ExecutorService pool, java.util.function.Supplier<T> work) {
        UsageScope scope = UsageContext.current();
        return CompletableFuture.supplyAsync(() -> UsageContext.callWith(scope, work), pool);
    }

    /** The task's result, or its own exception rethrown (not wrapped), so failure messages stay readable. */
    private static <T> T join(CompletableFuture<T> f) {
        try {
            return f.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof RuntimeException r) throw r;
            if (cause instanceof Error er) throw er;
            throw new IllegalStateException(cause.getMessage(), cause);
        }
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private static String shortId(String id) {
        return id == null ? "run" : id.substring(0, Math.min(8, id.length()));
    }

    private static ThreadFactory named(String prefix) {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + "-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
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
