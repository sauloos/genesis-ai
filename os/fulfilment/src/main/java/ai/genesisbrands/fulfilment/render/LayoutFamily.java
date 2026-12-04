package ai.genesisbrands.fulfilment.render;

import java.util.List;
import java.util.Locale;

/**
 * The fixed HTML layouts the engine knows. An asset kind picks a family; the model picks one of
 * the family's {@link #variants()} and writes the copy. Layouts never come from the model.
 */
public enum LayoutFamily {

    /** Small cards: business card, compliment slip, hang tag, thank-you card, label, voucher. */
    CARD(List.of("centered", "split", "edge", "minimal")),
    /** Page documents: letterhead, invoice, quote, document template. */
    DOCUMENT(List.of("classic", "banded", "sidebar")),
    /** Headline-led pieces: flyer, poster, banners, menus, social posts, slides. */
    POSTER(List.of("headline-top", "headline-bottom", "centered", "split")),
    /** A single mark on its own: apparel art, embroidery, stickers, avatars. */
    MARK(List.of("logo", "wordmark", "logo-and-wordmark", "logo-and-tagline", "badge")),
    /** A repeating surface: pattern tile, tissue, tape, mug wrap. */
    PATTERN(List.of("dots", "stripes", "grid", "waves", "chevrons", "circles", "logo-repeat")),
    /** A sheet of graphic elements or icons. */
    SHEET(List.of("grid", "row"));

    private final List<String> variants;

    LayoutFamily(List<String> variants) {
        this.variants = variants;
    }

    public List<String> variants() {
        return variants;
    }

    /** The variant when it belongs to this family, else the family's first. */
    public String variantOr(String requested) {
        if (requested == null) return variants.get(0);
        String v = requested.trim().toLowerCase(Locale.ROOT);
        return variants.contains(v) ? v : variants.get(0);
    }

    /** Parses a family name, case-insensitively; null when blank or unknown. */
    public static LayoutFamily parse(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            return valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
