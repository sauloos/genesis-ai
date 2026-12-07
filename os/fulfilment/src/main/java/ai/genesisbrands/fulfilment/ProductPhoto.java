package ai.genesisbrands.fulfilment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * A photo of a blank product that clients' designs are composited onto: two or three per
 * product type (asset kind), shared by every template of that kind, or one template's own when
 * {@link #templateId} is set (a template's own photos replace its kind's).
 * <p>
 * Admins upload or generate the photo, then mark where the design goes. A photo reaches clients
 * only when it is {@link #active}, which requires a print area.
 * <ul>
 *   <li>{@code printAreaJson}: {@code {x, y, w, h}} in the photo's pixels, or with
 *       {@code corners: [[x,y] ×4]} (top-left, top-right, bottom-right, bottom-left) for a surface
 *       at an angle.</li>
 *   <li>{@code transformJson}: {@code {fit: contain|cover, rotate, opacity, blend: normal|multiply}}.</li>
 * </ul>
 */
@Entity
@Table(name = "product_photos", indexes = {
    @Index(name = "idx_product_photos_kind", columnList = "asset_kind, active"),
    @Index(name = "idx_product_photos_template", columnList = "template_id")})
@Data
@NoArgsConstructor
public class ProductPhoto {

    public static final String READY = "READY";
    public static final String GENERATING = "GENERATING";
    public static final String FAILED = "FAILED";

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "asset_kind", nullable = false, length = 60)
    private String assetKind;

    /** Null: every template of the kind. Set: that template only. */
    @Column(name = "template_id", length = 36)
    private String templateId;

    /** What the shot is, for admins (e.g. "Studio, front", "Worn", "On the counter"). */
    @Column(length = 120)
    private String label;

    /** The photo in blob storage; null while it is being generated. */
    @Column(name = "image_key", length = 300)
    private String imageKey;

    private Integer width;
    private Integer height;

    /**
     * Where the product is in the photo: a grey PNG in blob storage (255 on the product). With it,
     * the photo is recoloured into each colour the product is sold in instead of needing a photo per
     * colour. Null: the photo only shows as photographed.
     */
    @Column(name = "mask_key", length = 300)
    private String maskKey;

    /** Null, or {@link #GENERATING} / {@link #FAILED} while the image model finds the product. */
    @Column(name = "mask_status", length = 20)
    private String maskStatus;

    /** Null, or {@link #GENERATING} / {@link #FAILED} while the vision model finds the print area. */
    @Column(name = "place_status", length = 20)
    private String placeStatus;

    @Column(name = "print_area_json", columnDefinition = "TEXT")
    private String printAreaJson;

    @Column(name = "transform_json", columnDefinition = "TEXT")
    private String transformJson;

    /**
     * A book scene rendered in 3D ({@code source = SCENE}): the photo itself ({@link #imageKey}) is
     * the scene with a white cover, and this holds the rest, {@code {darkKey, uvKey, gain,
     * cover: {widthMm, heightMm, spineMm, wrapMm, hingeMm, faceInsetMm}}}. A book's cover file is
     * laid on it with the scene's own light ({@code BookScene}); its print area is not used.
     */
    @Column(name = "scene_json", columnDefinition = "TEXT")
    private String sceneJson;

    /**
     * The sectors the scene is for, a JSON list of keys ({@code ["coffee"]}); null or empty: a
     * general photo for every client. Clients see their own sector's photos first, then the
     * general ones, and never another sector's ({@code ProductPhotoService.forTemplate(t, clientRef)}).
     */
    @Column(name = "sector_tags_json", columnDefinition = "TEXT")
    private String sectorTagsJson;

    /**
     * What the product sits on or is, in the client's words ("Coffee bag", "Jar"): the name of the
     * photo in the drawer's "Show it on…" choice. Null: the photo is not offered as a choice.
     */
    @Column(name = "shows_on", length = 60)
    private String showsOn;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active;

    /** UPLOAD, GENERATED or SCENE. */
    @Column(length = 20)
    private String source;

    /** The prompt a generated photo was made from. */
    @Column(columnDefinition = "TEXT")
    private String prompt;

    /** READY, GENERATING or FAILED. */
    @Column(length = 20)
    private String status = READY;

    @Column(length = 500)
    private String error;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        if (id == null) id = UUID.randomUUID().toString();
        if (createdAt == null) createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    /** Changes whenever the photo or its placement does: part of every composite's cache key. */
    public long version() {
        return updatedAt == null ? 0 : updatedAt.toEpochMilli();
    }
}
