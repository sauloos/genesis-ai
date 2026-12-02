package ai.genesisbrands.controller;

import ai.genesisbrands.agent.brandbook.BrandBookInput;
import ai.genesisbrands.agent.brandbook.BrandBookTemplateRenderer;
import ai.genesisbrands.model.AgentRegenerationJob;
import ai.genesisbrands.model.ClientUser;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.EngagementDirectionVersion;
import ai.genesisbrands.repository.AgentRegenerationJobRepository;
import ai.genesisbrands.repository.EngagementDirectionVersionRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import ai.genesisbrands.security.ClientAuthHelper;
import ai.genesisbrands.service.AgentRegenerationService;
import ai.genesisbrands.service.BlobStorageService;
import ai.genesisbrands.service.BrandBookPreviewCache;
import ai.genesisbrands.service.EngagementOrchestratorService;
import ai.genesisbrands.service.PhotoSourcingService;
import ai.genesisbrands.service.EngagementOrchestratorService.DirectionOutput;
import ai.genesisbrands.service.EngagementOrchestratorService.EngagementResults;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api/engagements")
@RequiredArgsConstructor
public class EngagementController {

    /** Pre-designs the client's kit once a direction is chosen (optional; absent in plain unit tests). */
    private ai.genesisbrands.service.StarterKitDelivery kitDelivery;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setKitDelivery(ai.genesisbrands.service.StarterKitDelivery kitDelivery) {
        this.kitDelivery = kitDelivery;
    }

    private static final Logger log = LoggerFactory.getLogger(EngagementController.class);

    private final EngagementRepository engagementRepo;
    private final ai.genesisbrands.service.DirectionEntitlements entitlements;
    private final EngagementOrchestratorService orchestrator;
    private final BrandBookTemplateRenderer pdfRenderer;
    private final BlobStorageService blobStorageService;
    private final PhotoSourcingService photoSourcingService;
    private final ObjectMapper objectMapper;
    private final AdminAuthHelper adminAuth;
    private final ClientAuthHelper clientAuthHelper;
    private final AgentRegenerationJobRepository regenerationJobRepo;
    private final AgentRegenerationService regenerationService;
    private final EngagementDirectionVersionRepository versionRepo;
    private final BrandBookPreviewCache previewCache;
    private final AdminSessionService adminSession;

    // ── Create ────────────────────────────────────────────────────────────────

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EngagementSummary create(@RequestBody CreateRequest req, HttpServletRequest httpReq) {
        // Flows start engagements server-side; over HTTP this is an operator tool, and every
        // run costs model spend.
        requireAdmin(httpReq);
        Engagement e = new Engagement();
        e.setId(UUID.randomUUID().toString());
        e.setSource(req.source() != null ? req.source() : Engagement.Source.CLIENT);
        e.setQuestionnaireResponseId(req.questionnaireResponseId());
        e.setEvalMode(Boolean.TRUE.equals(req.evalMode()));
        e.setClientEmail(req.clientEmail());
        e.setClientName(req.clientName());
        e.setClientUserId(req.clientUserId());
        engagementRepo.save(e);
        orchestrator.runEngagement(e.getId());
        return EngagementSummary.of(e);
    }

    // ── Import (admin only) ───────────────────────────────────────────────────

    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    public EngagementSummary importResults(@RequestBody ImportRequest req, HttpServletRequest httpReq) {
        requireAdmin(httpReq);
        Engagement e = new Engagement();
        e.setId(UUID.randomUUID().toString());
        e.setSource(req.source() != null ? req.source() : Engagement.Source.SIMULATION);
        e.setClientEmail(req.clientEmail());
        e.setClientName(req.clientName());
        e.setStatus(Engagement.Status.DONE);
        try {
            e.setResultsJson(objectMapper.writeValueAsString(req.results()));
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid results JSON: " + ex.getMessage());
        }
        return EngagementSummary.of(engagementRepo.save(e));
    }

    // ── Read ──────────────────────────────────────────────────────────────────

    @GetMapping
    public List<EngagementSummary> list(@RequestParam(required = false) String source,
                                        HttpServletRequest req) {
        requireAdmin(req);
        List<Engagement> rows = source != null
            ? engagementRepo.findAllBySourceOrderByCreatedAtDesc(Engagement.Source.valueOf(source.toUpperCase()))
            : engagementRepo.findAllByOrderByCreatedAtDesc();
        return rows.stream().map(EngagementSummary::ofAdmin).toList();
    }

    @GetMapping("/mine")
    public List<EngagementSummary> mine(HttpServletRequest req) {
        String clientUserId = resolveClientUserId(req);
        if (clientUserId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required");
        }
        return engagementRepo.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId).stream()
            .map(EngagementSummary::of).toList();
    }

    @GetMapping("/{id}")
    public EngagementDetail get(@PathVariable String id, HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        // An unclaimed engagement (a visitor who hasn't signed in yet) is reachable only by its
        // unguessable id; once claimed, only its owner or an admin can read it.
        if (e.getClientUserId() != null && !isAdmin(req)) requireOwner(e, req);

        EngagementResults results = null;
        if (e.getResultsJson() != null) {
            try {
                results = objectMapper.readValue(e.getResultsJson(), EngagementResults.class);
            } catch (Exception ex) {
                // results stay null — client will see DONE status but no data
            }
        }

        boolean adminAccess = isAdmin(req);
        String clientUserId = resolveClientUserId(req);
        boolean ownsEngagement = clientUserId != null && clientUserId.equals(e.getClientUserId());
        boolean downloadAllowed = adminAccess || e.getPaymentStatus() == Engagement.PaymentStatus.PAID;

        // Server-enforced lock: a direction the client does not own (unpaid, or outside the package)
        // is reduced to a preview, with no file paths, logo image, SVG or playbook.
        if (results != null && !adminAccess && results.directions() != null) {
            final Engagement owned = e;
            results = new EngagementResults(results.directions().stream()
                .map(d -> entitlements.owns(owned, d.direction()) ? d : d.previewOnly()).toList());
        }

        return new EngagementDetail(adminAccess ? EngagementSummary.ofAdmin(e) : EngagementSummary.of(e), results, adminAccess, downloadAllowed, ownsEngagement);
    }

    // ── Claim (attach an anonymous engagement to the signed-in client) ─────────

    @PostMapping("/{id}/claim")
    public EngagementSummary claim(@PathVariable String id, HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));

        String clientUserId = resolveClientUserId(req);
        if (clientUserId == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sign in required to claim this engagement");
        }
        if (e.getClientUserId() != null && !e.getClientUserId().equals(clientUserId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This engagement is already linked to another account");
        }
        if (e.getClientUserId() == null) {
            e.setClientUserId(clientUserId);
            e.setUpdatedAt(Instant.now());
            engagementRepo.save(e);
        }
        return EngagementSummary.of(e);
    }

    // ── Direction choice (results page) ─────────────────────────────────────────

    @PostMapping("/{id}/choose-direction")
    public EngagementSummary chooseDirection(@PathVariable String id,
                                              @RequestBody ChooseDirectionRequest req,
                                              HttpServletRequest servletReq) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        requireOwner(e, servletReq);

        if (e.getStatus() != Engagement.Status.DONE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Engagement is not finished yet");
        }
        DirectionOutput chosen = findDirection(e, req.direction());
        if (chosen == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown direction: " + req.direction());
        }
        entitlements.requireMayChoose(e, chosen.direction());
        e.setChosenDirection(chosen.direction().toUpperCase());
        e.setUpdatedAt(Instant.now());
        Engagement saved = engagementRepo.save(e);
        if (kitDelivery != null) kitDelivery.deliverForClient(saved.getClientUserId());
        return EngagementSummary.of(saved);
    }

    // ── Watermarked preview (free, pre-payment) ─────────────────────────────────

    @GetMapping("/{id}/preview/{direction}")
    public ResponseEntity<byte[]> preview(@PathVariable String id,
                                           @PathVariable String direction,
                                           HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        requireOwner(e, req);

        DirectionOutput dir = findDirection(e, direction);
        if (dir == null) return ResponseEntity.notFound().build();

        BrandBookInput input = new BrandBookInput(
            dir.brief(), dir.playbook(), dir.copy(), dir.visualIdentity(), dir.logo()
        );
        // The cover is keyed by what it is drawn from, so a regenerated direction gets a new one
        // and an unchanged one is never rendered twice, across page loads and restarts.
        String hash;
        try {
            hash = contentHash(dir);
        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        String etag = "\"" + hash + "\"";
        if (etag.equals(req.getHeader(HttpHeaders.IF_NONE_MATCH))) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                .header(HttpHeaders.ETAG, etag).header(HttpHeaders.CACHE_CONTROL, "private, no-cache").build();
        }
        String blobPath = "previews/%s/%s-%s.jpg".formatted(id, dir.direction().toLowerCase(), hash);
        byte[] jpeg;
        try {
            byte[] stored;
            try {
                stored = blobStorageService.download(blobPath);
            } catch (Exception missing) {
                stored = null;
            }
            if (stored != null && stored.length > 0) {
                jpeg = stored;
            } else {
                jpeg = previewCache.get(blobPath, () -> pdfRenderer.renderPreviewImage(input, dir.brandBook()));
                try {
                    blobStorageService.upload(blobPath, jpeg);
                } catch (Exception ex) {
                    log.warn("Could not store cover {}: {}", blobPath, ex.getMessage());
                }
            }
        } catch (Exception ex) {
            log.error("Preview render failed for engagement {} direction {}: {}", id, direction, ex.getMessage(), ex);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.ok()
            .contentType(MediaType.IMAGE_JPEG)
            .header(HttpHeaders.ETAG, etag)
            .header(HttpHeaders.CACHE_CONTROL, "private, no-cache")
            .body(jpeg);
    }

    // ── Public direction thumbnail (no auth — engagement UUID is the access token) ───

    /**
     * Serves the cover-page thumbnail JPEG for a direction without requiring authentication.
     * <p>
     * Access model: the engagement UUID is treated as an unforgeable token. Only thumbnails
     * (JPEG, pre-payment preview) are served here — PDFs and logo ZIPs remain behind the
     * owner + paid-status gate on {@code /pdf/} and {@code /logos/}.
     * </p>
     * <ul>
     *   <li>Engagement not found or not in DONE state → 404.</li>
     *   <li>Direction unknown → 404.</li>
     *   <li>Thumbnail not yet stored in blob storage → 404 (never generates on demand).</li>
     * </ul>
     */
    @GetMapping("/{id}/directions/{direction}/thumbnail")
    public ResponseEntity<byte[]> directionThumbnail(@PathVariable String id,
                                                      @PathVariable String direction) {
        Engagement e = engagementRepo.findById(id).orElse(null);
        if (e == null || e.getStatus() != Engagement.Status.DONE) {
            return ResponseEntity.notFound().build();
        }

        DirectionOutput dir = findDirection(e, direction);
        if (dir == null) return ResponseEntity.notFound().build();

        String hash;
        try {
            hash = contentHash(dir);
        } catch (Exception ex) {
            log.warn("Could not compute thumbnail hash for engagement {} direction {}: {}", id, direction, ex.getMessage());
            return ResponseEntity.notFound().build();
        }

        String blobPath = "previews/%s/%s-%s.jpg".formatted(id, dir.direction().toLowerCase(), hash);
        byte[] jpeg;
        try {
            jpeg = blobStorageService.download(blobPath);
        } catch (Exception ex) {
            // Thumbnail not stored yet — the owner preview endpoint generates it on first load
            return ResponseEntity.notFound().build();
        }
        if (jpeg == null || jpeg.length == 0) return ResponseEntity.notFound().build();

        String etag = "\"" + hash + "\"";
        return ResponseEntity.ok()
            .contentType(MediaType.IMAGE_JPEG)
            .header(HttpHeaders.ETAG, etag)
            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400, immutable")
            .body(jpeg);
    }

    // ── Public share-card HTML (no auth — engagement UUID is the access token) ──

    /**
     * Returns a styled 1200×630 HTML share card for a direction, suitable for
     * Open Graph screenshots and browser preview. No authentication required —
     * the engagement UUID is the access token, same model as the thumbnail.
     * <ul>
     *   <li>Engagement not found or not in DONE state → 404.</li>
     *   <li>Direction unknown → 404.</li>
     * </ul>
     */
    @GetMapping(value = "/{id}/directions/{direction}/share-card", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> directionShareCard(@PathVariable String id,
                                                      @PathVariable String direction) {
        Engagement e = engagementRepo.findById(id).orElse(null);
        if (e == null || e.getStatus() != Engagement.Status.DONE) {
            return ResponseEntity.notFound().build();
        }
        DirectionOutput dir = findDirection(e, direction);
        if (dir == null) return ResponseEntity.notFound().build();

        // Extract display data — fall back gracefully when agents haven't populated a field.
        String brandName = dir.brief() != null && dir.brief().brand() != null
            ? dir.brief().brand().name() : "Genesis Brand";
        String tagline = dir.copy() != null && dir.copy().tagline() != null
            ? dir.copy().tagline() : "";
        String directionLabel = capitalize(dir.direction());

        // Pick the two dominant palette colours for the card gradient.
        String bgColor = "#0f0f0f";
        String accentColor = "#c8a97e";
        if (dir.visualIdentity() != null && dir.visualIdentity().colorPalette() != null
                && !dir.visualIdentity().colorPalette().isEmpty()) {
            var palette = dir.visualIdentity().colorPalette();
            bgColor = palette.get(0).hex();
            accentColor = palette.size() > 1 ? palette.get(1).hex() : palette.get(0).hex();
        }

        String headlineFont = dir.visualIdentity() != null
            && dir.visualIdentity().typography() != null
            && dir.visualIdentity().typography().headlineFont() != null
            ? dir.visualIdentity().typography().headlineFont() : "Georgia";

        String html = ShareCardHtml.render(brandName, tagline, directionLabel, bgColor, accentColor, headlineFont);
        return ResponseEntity.ok()
            .header(HttpHeaders.CACHE_CONTROL, "public, max-age=86400")
            .header(HttpHeaders.CONTENT_TYPE, "text/html;charset=UTF-8")
            .body(html);
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
    }

    private String contentHash(DirectionOutput dir) throws Exception {
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(objectMapper.writeValueAsBytes(dir));
        return java.util.HexFormat.of().formatHex(digest, 0, 8);
    }

    /**
     * Admin credentials as {@code AdminAgentApiFilter} accepts them: HTTP Basic, or the signed
     * session cookie the admin pages carry on same-origin fetches. The shared X-Api-Key ships in
     * public JS, so it never counts.
     */
    private boolean isAdmin(HttpServletRequest req) {
        return adminSession.hasValidSession(req) || adminAuth.isAdminRequest(req);
    }

    private void requireAdmin(HttpServletRequest req) {
        if (!isAdmin(req)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Admin credentials required");
        }
    }

    private void requireOwner(Engagement e, HttpServletRequest req) {
        String clientUserId = resolveClientUserId(req);
        if (clientUserId == null || !clientUserId.equals(e.getClientUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not the owner of this engagement");
        }
    }

    private DirectionOutput findDirection(Engagement e, String direction) {
        EngagementResults results;
        try {
            results = objectMapper.readValue(e.getResultsJson(), EngagementResults.class);
        } catch (Exception ex) {
            return null;
        }
        return results.directions().stream()
            .filter(d -> d.direction().equalsIgnoreCase(direction))
            .findFirst()
            .orElse(null);
    }

    // ── Agent regeneration (client-triggered, per agentId pluggable-agent view) ─

    @PostMapping("/{id}/agents/{agentId}/regenerate")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RegenerationJobSummary regenerate(@PathVariable String id,
                                              @PathVariable String agentId,
                                              @RequestBody RegenerateRequest req,
                                              HttpServletRequest servletReq) {
        String clientUserId = resolveClientUserId(servletReq);
        AgentRegenerationJob job = regenerationService.requestRegeneration(
            id, req.direction(), agentId, req.feedback(), clientUserId);
        return RegenerationJobSummary.of(job);
    }

    @GetMapping("/{id}/agents/regenerations/{jobId}")
    public RegenerationJobSummary regenerationStatus(@PathVariable String id,
                                                       @PathVariable String jobId,
                                                       HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        requireOwner(e, req);

        AgentRegenerationJob job = regenerationJobRepo.findById(jobId)
            .orElseThrow(() -> new NoSuchElementException("Regeneration job not found: " + jobId));
        if (!job.getEngagementId().equals(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Job does not belong to this engagement");
        }
        return RegenerationJobSummary.of(job);
    }

    @PostMapping("/{id}/agents/regenerations/{jobId}/approve")
    public RegenerationJobSummary approveRegeneration(@PathVariable String id,
                                                        @PathVariable String jobId,
                                                        HttpServletRequest req) {
        AgentRegenerationJob job = regenerationJobRepo.findById(jobId)
            .orElseThrow(() -> new NoSuchElementException("Regeneration job not found: " + jobId));
        if (!job.getEngagementId().equals(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Job does not belong to this engagement");
        }
        String clientUserId = resolveClientUserId(req);
        return RegenerationJobSummary.of(regenerationService.approve(jobId, clientUserId));
    }

    @PostMapping("/{id}/agents/regenerations/{jobId}/reject")
    public RegenerationJobSummary rejectRegeneration(@PathVariable String id,
                                                       @PathVariable String jobId,
                                                       @RequestBody(required = false) RejectRequest body,
                                                       HttpServletRequest req) {
        AgentRegenerationJob job = regenerationJobRepo.findById(jobId)
            .orElseThrow(() -> new NoSuchElementException("Regeneration job not found: " + jobId));
        if (!job.getEngagementId().equals(id)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Job does not belong to this engagement");
        }
        String clientUserId = resolveClientUserId(req);
        return RegenerationJobSummary.of(regenerationService.reject(jobId, clientUserId, body == null ? null : body.note()));
    }

    /** {@code note} is optional: why the client discarded the draft. */
    public record RejectRequest(String note) {}

    // ── Direction version history (append-only, archived on each approval) ──────

    @GetMapping("/{id}/directions/{direction}/versions")
    public List<VersionSummary> listVersions(@PathVariable String id,
                                              @PathVariable String direction,
                                              HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        requireOwner(e, req);

        return versionRepo.findByEngagementIdAndDirectionOrderByVersionNumberDesc(id, direction.toUpperCase())
            .stream()
            .map(v -> new VersionSummary(v.getVersionNumber(), v.getCreatedAt()))
            .toList();
    }

    @GetMapping("/{id}/directions/{direction}/versions/{versionNumber}")
    public DirectionOutput getVersion(@PathVariable String id,
                                       @PathVariable String direction,
                                       @PathVariable int versionNumber,
                                       HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        requireOwner(e, req);
        boolean downloadAllowed = isAdmin(req) || e.getPaymentStatus() == Engagement.PaymentStatus.PAID;

        EngagementDirectionVersion version = versionRepo
            .findByEngagementIdAndDirectionAndVersionNumber(id, direction.toUpperCase(), versionNumber)
            .orElseThrow(() -> new NoSuchElementException("Version not found: " + versionNumber));
        try {
            DirectionOutput out = objectMapper.readValue(version.getDirectionOutputJson(), DirectionOutput.class);
            boolean ownsIt = isAdmin(req) || entitlements.owns(e, direction);
            return downloadAllowed && ownsIt ? out : out.previewOnly();
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not parse stored version");
        }
    }

    // ── Payment placeholder ───────────────────────────────────────────────────

    @PostMapping("/{id}/request-payment")
    public EngagementSummary requestPayment(@PathVariable String id, @RequestBody PaymentRequest req,
                                            HttpServletRequest httpReq) {
        requireAdmin(httpReq);
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        if (e.getClientEmail() == null) e.setClientEmail(req.email());
        if (e.getClientName() == null) e.setClientName(req.name());
        e.setPaymentStatus(Engagement.PaymentStatus.REQUESTED);
        e.setUpdatedAt(Instant.now());
        return EngagementSummary.of(engagementRepo.save(e));
    }

    @PostMapping("/{id}/mark-paid")
    public EngagementSummary markPaid(@PathVariable String id, HttpServletRequest req) {
        requireAdmin(req);
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));
        e.setPaymentStatus(Engagement.PaymentStatus.PAID);
        e.setPaidAt(Instant.now());
        e.setUpdatedAt(Instant.now());
        return EngagementSummary.of(engagementRepo.save(e));
    }

    // ── PDF download ──────────────────────────────────────────────────────────

    @GetMapping("/{id}/pdf/{direction}")
    public ResponseEntity<byte[]> downloadPdf(@PathVariable String id,
                                               @PathVariable String direction,
                                               HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));

        boolean adminAccess = isAdmin(req);
        if (!adminAccess) requireOwner(e, req);
        if (!adminAccess && e.getPaymentStatus() != Engagement.PaymentStatus.PAID) {
            return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED).build();
        }
        if (!adminAccess) entitlements.requireOwns(e, direction);

        EngagementResults results;
        try {
            results = objectMapper.readValue(e.getResultsJson(), EngagementResults.class);
        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }

        DirectionOutput dir = results.directions().stream()
            .filter(d -> d.direction().equalsIgnoreCase(direction))
            .findFirst()
            .orElse(null);
        if (dir == null) return ResponseEntity.notFound().build();

        String safeName = dir.brief().brand().name().replaceAll("[^a-zA-Z0-9]+", "-");
        String filename = safeName + "-" + direction.toLowerCase() + "-brand-book.pdf";

        // Fast path: serve the PDF that was already rendered and stored by the pipeline.
        // Falls back to on-demand Playwright render for Playground sessions or if blob
        // storage wasn't configured when the engagement ran.
        if (dir.pdfBlobPath() != null) {
            try {
                byte[] stored = blobStorageService.download(dir.pdfBlobPath());
                return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_PDF)
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                    .body(stored);
            } catch (Exception ex) {
                log.warn("Stored PDF not found at {} — re-rendering on demand: {}", dir.pdfBlobPath(), ex.getMessage());
            }
        }

        // Source the direction's photos before re-rendering when it has none yet (blob storage
        // wasn't available when the engagement ran); a direction that has them keeps them.
        // Falls back to brand-context keywords when imageKeywords is absent (older sessions).
        List<String> keywords = dir.visualIdentity() != null
            ? dir.visualIdentity().imageKeywords() : null;
        if (keywords == null || keywords.isEmpty()) {
            var brand = dir.brief() != null ? dir.brief().brand() : null;
            if (brand != null) {
                keywords = Stream.of(brand.industry(), brand.coreOffer(), brand.differentiator(), brand.tone())
                    .filter(s -> s != null && !s.isBlank())
                    .collect(Collectors.toList());
            }
        }
        if (keywords != null && !keywords.isEmpty()) {
            try {
                photoSourcingService.ensurePhotos(dir.brief().engagementId(), dir.brief().direction().name(), keywords);
            } catch (Exception ex) {
                log.warn("Photo sourcing before re-render failed (non-fatal): {}", ex.getMessage());
            }
        }

        BrandBookInput input = new BrandBookInput(
            dir.brief(), dir.playbook(), dir.copy(), dir.visualIdentity(), dir.logo()
        );
        byte[] pdf;
        try {
            pdf = pdfRenderer.render(input, dir.brandBook());
        } catch (Exception ex) {
            log.error("On-demand PDF render failed for engagement {} direction {}: {}", id, direction, ex.getMessage(), ex);
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
            .body(pdf);
    }

    @GetMapping("/{id}/logos/{direction}")
    public ResponseEntity<byte[]> downloadLogoZip(@PathVariable String id,
                                                   @PathVariable String direction,
                                                   HttpServletRequest req) {
        Engagement e = engagementRepo.findById(id)
            .orElseThrow(() -> new NoSuchElementException("Engagement not found: " + id));

        boolean adminAccess = isAdmin(req);
        if (!adminAccess) requireOwner(e, req);
        if (!adminAccess && e.getPaymentStatus() != Engagement.PaymentStatus.PAID) {
            return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED).build();
        }
        if (!adminAccess) entitlements.requireOwns(e, direction);

        EngagementResults results;
        try {
            results = objectMapper.readValue(e.getResultsJson(), EngagementResults.class);
        } catch (Exception ex) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
        }

        DirectionOutput dir = results.directions().stream()
            .filter(d -> d.direction().equalsIgnoreCase(direction))
            .findFirst()
            .orElse(null);
        if (dir == null || dir.logoZipBlobPath() == null) return ResponseEntity.notFound().build();

        try {
            byte[] zip = blobStorageService.download(dir.logoZipBlobPath());
            String filename = dir.brief().brand().name().replaceAll("[^a-zA-Z0-9]+", "-")
                + "-" + direction.toLowerCase() + "-logos.zip";
            return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/zip"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body(zip);
        } catch (Exception ex) {
            log.warn("Logo ZIP not found at {}: {}", dir.logoZipBlobPath(), ex.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private String resolveClientUserId(HttpServletRequest req) {
        return clientAuthHelper.resolve(req).map(ClientUser::getId).orElse(null);
    }

    // ── DTOs ──────────────────────────────────────────────────────────────────

    public record CreateRequest(
        Engagement.Source source,
        String questionnaireResponseId,
        Boolean evalMode,
        String clientEmail,
        String clientName,
        String clientUserId
    ) {}

    public record PaymentRequest(String email, String name) {}

    public record ChooseDirectionRequest(String direction) {}

    public record RegenerateRequest(String direction, String feedback) {}

    public record RegenerationJobSummary(
        String id, String engagementId, String direction, String agentId,
        String status, String errorMessage, String draftOutputJson, Instant createdAt, Instant completedAt
    ) {
        static RegenerationJobSummary of(AgentRegenerationJob job) {
            return new RegenerationJobSummary(
                job.getId(), job.getEngagementId(), job.getDirection(), job.getAgentId(),
                job.getStatus().name(), job.getErrorMessage(), job.getDraftOutputJson(),
                job.getCreatedAt(), job.getCompletedAt()
            );
        }
    }

    public record VersionSummary(int versionNumber, Instant createdAt) {}

    public record ImportRequest(
        Engagement.Source source,
        String clientEmail,
        String clientName,
        EngagementResults results
    ) {}

    public record EngagementSummary(
        String id,
        String source,
        String status,
        String paymentStatus,
        String clientEmail,
        String clientName,
        String chosenDirection,
        String errorMessage,
        String errorCode,
        Instant createdAt,
        Instant updatedAt
    ) {
        /** What a customer sees when a run failed; the raw exception text never leaves the server. */
        public static final String SAFE_ERROR_MESSAGE =
            "Something went wrong while creating your brand. Our team has been notified. Please try again shortly or contact support.";
        public static final String ERROR_CODE = "ENGAGEMENT_FAILED";

        /** Customer-safe: the raw error text is replaced by a plain message plus a code. */
        static EngagementSummary of(Engagement e) {
            boolean failed = e.getErrorMessage() != null && !e.getErrorMessage().isBlank();
            return build(e, failed ? SAFE_ERROR_MESSAGE : null, failed ? ERROR_CODE : null);
        }

        /** Admin-only: keeps the raw error text for diagnosis. */
        public static EngagementSummary ofAdmin(Engagement e) {
            boolean failed = e.getErrorMessage() != null && !e.getErrorMessage().isBlank();
            return build(e, e.getErrorMessage(), failed ? ERROR_CODE : null);
        }

        private static EngagementSummary build(Engagement e, String message, String code) {
            return new EngagementSummary(
                e.getId(), e.getSource().name(), e.getStatus().name(),
                e.getPaymentStatus().name(), e.getClientEmail(), e.getClientName(),
                e.getChosenDirection(), message, code, e.getCreatedAt(), e.getUpdatedAt()
            );
        }
    }

    public record EngagementDetail(
        EngagementSummary summary,
        EngagementResults results,
        boolean adminAccess,
        boolean downloadAllowed,
        boolean ownsEngagement
    ) {}
}
