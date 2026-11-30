package ai.genesisbrands.model;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "themes")
@Data
@NoArgsConstructor
public class Theme {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, length = 32)
    private String version;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false)
    private boolean active = false;

    @Column(nullable = false)
    private boolean builtIn = false;

    @Column(name = "css_content", nullable = false, columnDefinition = "TEXT")
    private String cssContent = "";

    @Lob
    @Column(name = "logo_content")
    private byte[] logoContent;

    @Column(name = "logo_content_type", length = 64)
    private String logoContentType;

    /** Shown as the page's meta description (flow-runtime head). Optional. */
    @Column(name = "meta_description", columnDefinition = "TEXT")
    private String metaDescription;

    @Lob
    @Column(name = "favicon_content")
    @com.fasterxml.jackson.annotation.JsonIgnore
    private byte[] faviconContent;

    @Column(name = "favicon_content_type", length = 64)
    @com.fasterxml.jackson.annotation.JsonIgnore
    private String faviconContentType;

    /** BASE (also when null, for rows written before variants existed) or CLIENT. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    private Kind kind = Kind.BASE;

    /** CLIENT only: the base theme the variant derives from. */
    @Column(name = "base_theme_id", length = 64)
    private String baseThemeId;

    /** CLIENT only: opaque client reference, never a tenant model. */
    @Column(name = "owner_ref", length = 128)
    private String ownerRef;

    @Column(name = "generated_at")
    private Instant generatedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    public enum Kind { BASE, CLIENT }

    public Kind getKind() {
        return kind == null ? Kind.BASE : kind;
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isClientVariant() {
        return getKind() == Kind.CLIENT;
    }
}
