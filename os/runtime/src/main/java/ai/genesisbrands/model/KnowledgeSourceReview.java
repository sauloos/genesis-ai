package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Quality review record for a Layer 1 knowledge source. Sources live in Qdrant (not SQL),
 * so we store reviews in a separate table keyed by {@code sourceId}.
 *
 * <ul>
 *   <li>{@code qualityScore} — 1–5 star rating, nullable until reviewed</li>
 *   <li>{@code reviewNotes} — optional free-text notes</li>
 *   <li>{@code reviewedAt}  — set when a score is first saved, updated on change</li>
 * </ul>
 */
@Entity
@Table(name = "knowledge_source_reviews")
@Data
@NoArgsConstructor
public class KnowledgeSourceReview {

    /** The Qdrant {@code source_id} this review belongs to. */
    @Id
    @Column(name = "source_id", length = 500)
    private String sourceId;

    /** 1–5 star quality score. Null = not yet reviewed. */
    @Column(name = "quality_score")
    private Integer qualityScore;

    /** Optional admin notes explaining the score. */
    @Column(name = "review_notes", columnDefinition = "TEXT")
    private String reviewNotes;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public KnowledgeSourceReview(String sourceId) {
        this.sourceId = sourceId;
    }
}
