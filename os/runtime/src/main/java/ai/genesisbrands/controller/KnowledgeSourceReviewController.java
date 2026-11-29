package ai.genesisbrands.controller;

import ai.genesisbrands.model.KnowledgeSourceReview;
import ai.genesisbrands.repository.KnowledgeSourceReviewRepository;
import ai.genesisbrands.security.AdminAuthHelper;
import ai.genesisbrands.security.AdminSessionService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Admin API for quality-reviewing Layer 1 knowledge sources.
 *
 * <ul>
 *   <li>{@code GET  /api/admin/knowledge/sources}        — list all source reviews (optionally filtered)</li>
 *   <li>{@code PATCH /api/admin/knowledge/sources/{id}/review} — create/update a review</li>
 *   <li>{@code DELETE /api/admin/knowledge/sources/{id}/review} — clear a review</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/admin/knowledge")
@RequiredArgsConstructor
public class KnowledgeSourceReviewController {

    private final KnowledgeSourceReviewRepository reviews;
    private final AdminAuthHelper adminAuth;
    private final AdminSessionService adminSession;

    // ── List reviews ──────────────────────────────────────────────────────────

    /**
     * Returns all reviews, optionally filtered.
     *
     * @param minQuality  only return sources with score >= this value (1–5)
     * @param unreviewed  when {@code true}, return only unreviewed sources (no score yet)
     * @param sourceIds   comma-separated list of source IDs to filter by
     */
    @GetMapping("/sources")
    public ResponseEntity<?> listReviews(
            HttpServletRequest req,
            @RequestParam(required = false) Integer minQuality,
            @RequestParam(required = false, defaultValue = "false") boolean unreviewed,
            @RequestParam(required = false) String sourceIds) {

        if (!admin(req)) return forbidden();

        List<KnowledgeSourceReview> all;

        if (unreviewed) {
            all = reviews.findByQualityScoreIsNull();
        } else if (minQuality != null) {
            all = reviews.findByQualityScoreGreaterThanEqual(minQuality);
        } else {
            all = reviews.findAll();
        }

        // If a specific set of sourceIds was requested, filter to them
        if (sourceIds != null && !sourceIds.isBlank()) {
            Set<String> ids = Arrays.stream(sourceIds.split(","))
                    .map(String::trim).filter(s -> !s.isBlank()).collect(Collectors.toSet());
            all = all.stream().filter(r -> ids.contains(r.getSourceId())).toList();
        }

        return ResponseEntity.ok(all.stream().map(KnowledgeSourceReviewController::view).toList());
    }

    /**
     * Returns the review for a single source, or 204 if none exists yet.
     */
    @GetMapping("/sources/{id}/review")
    public ResponseEntity<?> getReview(HttpServletRequest req, @PathVariable String id) {
        if (!admin(req)) return forbidden();
        return reviews.findById(id)
                .map(r -> ResponseEntity.ok(view(r)))
                .orElse(ResponseEntity.noContent().build());
    }

    // ── Upsert review ─────────────────────────────────────────────────────────

    /**
     * Create or update the quality review for a source.
     *
     * <pre>
     * PATCH /api/admin/knowledge/sources/{id}/review
     * { "qualityScore": 4, "reviewNotes": "Very thorough and well-sourced" }
     * </pre>
     */
    @PatchMapping("/sources/{id}/review")
    public ResponseEntity<?> saveReview(
            HttpServletRequest req,
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {

        if (!admin(req)) return forbidden();

        Object scoreObj = body.get("qualityScore");
        if (scoreObj == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "qualityScore is required"));
        }

        int score;
        try {
            score = Integer.parseInt(scoreObj.toString());
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "qualityScore must be an integer"));
        }
        if (score < 1 || score > 5) {
            return ResponseEntity.badRequest().body(Map.of("error", "qualityScore must be between 1 and 5"));
        }

        String notes = body.containsKey("reviewNotes") ? (String) body.get("reviewNotes") : null;

        KnowledgeSourceReview review = reviews.findById(id).orElseGet(() -> new KnowledgeSourceReview(id));
        review.setQualityScore(score);
        if (notes != null) review.setReviewNotes(notes.isBlank() ? null : notes);
        review.setReviewedAt(Instant.now());

        return ResponseEntity.ok(view(reviews.save(review)));
    }

    // ── Delete review ─────────────────────────────────────────────────────────

    @DeleteMapping("/sources/{id}/review")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<?> deleteReview(HttpServletRequest req, @PathVariable String id) {
        if (!admin(req)) return forbidden();
        reviews.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    // ── Stats ─────────────────────────────────────────────────────────────────

    /**
     * Returns aggregate review stats: total reviews, by-score breakdown.
     */
    @GetMapping("/sources/review-stats")
    public ResponseEntity<?> stats(HttpServletRequest req) {
        if (!admin(req)) return forbidden();

        List<KnowledgeSourceReview> all = reviews.findAll();
        long reviewed = all.stream().filter(r -> r.getQualityScore() != null).count();
        long highQuality = all.stream().filter(r -> r.getQualityScore() != null && r.getQualityScore() >= 4).count();
        long poor = all.stream().filter(r -> r.getQualityScore() != null && r.getQualityScore() <= 2).count();

        Map<Integer, Long> byScore = all.stream()
                .filter(r -> r.getQualityScore() != null)
                .collect(Collectors.groupingBy(KnowledgeSourceReview::getQualityScore, Collectors.counting()));

        return ResponseEntity.ok(Map.of(
                "reviewed", reviewed,
                "highQuality", highQuality,
                "poor", poor,
                "byScore", byScore
        ));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean admin(HttpServletRequest req) {
        return adminAuth.isAdminRequest(req) || adminSession.hasValidSession(req);
    }

    private static ResponseEntity<?> forbidden() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", "Forbidden"));
    }

    private static Map<String, Object> view(KnowledgeSourceReview r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sourceId", r.getSourceId());
        m.put("qualityScore", r.getQualityScore());
        m.put("reviewNotes", r.getReviewNotes());
        m.put("reviewedAt", r.getReviewedAt() != null ? r.getReviewedAt().toString() : null);
        m.put("createdAt", r.getCreatedAt() != null ? r.getCreatedAt().toString() : null);
        return m;
    }
}
