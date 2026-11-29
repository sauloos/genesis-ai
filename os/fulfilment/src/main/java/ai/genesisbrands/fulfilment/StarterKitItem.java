package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

/**
 * One item of a {@link StarterKit}.
 * <ul>
 *   <li>{@code kind} {@link #DIGITAL}: applying the kit runs the template's asset agent (or
 *       {@code agentId} when set) and stores the result as a READY {@link ClientAsset}.</li>
 *   <li>{@code kind} {@link #DRAFT}: applying the kit creates a DRAFT {@link ClientResource} with
 *       a mockup, ready for the client to set up and order.</li>
 * </ul>
 * {@code freeQty} is the perk (how many the client gets free on first order; 0 = none).
 * {@code sectorTagsJson} (a JSON list) narrows the item to sectors; empty means every sector.
 * {@link StarterKitSelector} filters items by the client's sector.
 */
@Entity
@Table(name = "starter_kit_items", indexes = {
    @Index(name = "idx_starter_kit_items_kit", columnList = "kit_id, sort_order")})
@Data
@NoArgsConstructor
public class StarterKitItem {

    public static final String DIGITAL = "DIGITAL";
    public static final String DRAFT = "DRAFT";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "kit_id", nullable = false, length = 36)
    private String kitId;

    @Column(name = "template_id", nullable = false, length = 36)
    private String templateId;

    /** Overrides the template's {@code producedBy} agent, or null. */
    @Column(name = "agent_id", length = 64)
    private String agentId;

    @Column(nullable = false, length = 10)
    private String kind = DRAFT;

    @Column(name = "free_qty", nullable = false)
    private int freeQty = 0;

    @Column(name = "sector_tags_json", columnDefinition = "TEXT")
    private String sectorTagsJson;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 0;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
    }
}
