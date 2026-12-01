package ai.genesisbrands.fulfilment.photos;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Default prompts for blank product photos: three scenes per product type, each asking for a
 * photo whose printable surface is completely blank so a client's design can be placed on it.
 * Admins can edit a prompt before generating; these are only the starting point.
 */
public final class PhotoPrompts {

    private PhotoPrompts() {}

    /** The three scenes every product type gets. */
    public record Scene(String key, String label) {}

    public static final List<Scene> SCENES = List.of(
        new Scene("studio", "Studio, front"),
        new Scene("context", "In use"),
        new Scene("detail", "Close-up, angled"));

    /** What a product is, its printable surface, and where it is used. */
    record Product(String subject, String surface, String context, double areaW, double areaH) {}

    private static final Map<String, Product> PRODUCTS = new LinkedHashMap<>();

    static {
        put("BUSINESS_CARD", "a single plain white business card, crisp edges, slight paper texture", "the face of the card", "lying on a wooden desk beside a laptop and a coffee cup, soft daylight", 0.46, 0.27);
        put("BUSINESS_CARD_PREMIUM", "a single thick premium uncoated white business card with a visible edge", "the face of the card", "held between two fingers above a stone tabletop, soft daylight", 0.46, 0.27);
        put("APPOINTMENT_CARD", "a single plain white appointment card", "the face of the card", "on a salon reception counter next to a small plant", 0.46, 0.27);
        put("COMPLIMENT_SLIP", "a plain white DL compliment slip", "the front of the slip", "tucked against a parcel on a desk", 0.55, 0.26);
        put("LETTERHEAD", "a single plain white A4 sheet of letterhead paper", "the whole sheet", "on a tidy office desk with a fountain pen beside it", 0.34, 0.68);
        put("ENVELOPE", "a plain white DL envelope, flap closed", "the front of the envelope", "on a desk with a stack of mail", 0.6, 0.3);
        put("FLYER", "a plain white A5 flyer", "the whole sheet", "pinned to a cork noticeboard in a cafe", 0.36, 0.7);
        put("POSTCARD", "a plain white postcard", "the front of the card", "propped against a coffee cup on a cafe table", 0.5, 0.34);
        put("BROCHURE", "a plain white closed tri-fold brochure", "the front panel", "on a reception desk with a small stack behind it", 0.28, 0.64);
        put("POSTER", "a plain white poster in a thin black frame", "the poster inside the frame", "hanging on a light painted wall in a bright studio", 0.4, 0.72);
        put("ART_PRINT", "a plain white art print in a thin oak frame", "the print inside the frame", "hanging above a sofa in a calm living room", 0.4, 0.62);
        put("CANVAS", "a plain white stretched canvas", "the canvas face", "hanging on a gallery wall, soft spotlight", 0.46, 0.66);
        put("STICKER", "a plain white round vinyl sticker", "the sticker face", "stuck on the lid of a closed laptop", 0.3, 0.45);
        put("LABEL", "a plain white rectangular product label", "the label face", "applied to an amber glass jar on a kitchen shelf", 0.3, 0.3);
        put("NOTEPAD", "a plain white A5 notepad with a glued top", "the top sheet", "on a desk next to a pencil", 0.4, 0.6);
        put("INVOICE", "a plain white A4 sheet", "the whole sheet", "on a desk beside a calculator", 0.34, 0.68);
        put("VOUCHER", "a plain white gift voucher card", "the front of the card", "half out of a white envelope on a table", 0.5, 0.28);
        put("DESK_SIGN", "a plain white acrylic desk sign on a clear stand", "the sign face", "on a reception counter", 0.5, 0.36);
        put("NAME_BADGE", "a plain white rectangular name badge", "the badge face", "pinned to the chest of a person wearing a dark shirt, face not shown", 0.4, 0.2);
        put("LANYARD", "a plain white lanyard with a blank white ID card", "the ID card", "worn by a person at a conference, face not shown", 0.24, 0.36);
        put("TSHIRT", "a plain white crew-neck cotton t-shirt", "the centre chest", "worn by a person standing against a plain wall, framed from shoulders to waist, face not shown", 0.28, 0.34);
        put("HOODIE", "a plain heather grey pullover hoodie", "the centre chest", "worn by a person outdoors in soft light, framed from shoulders to waist, face not shown", 0.26, 0.26);
        put("CAP", "a plain white six-panel baseball cap", "the front panel", "resting on a wooden bench", 0.24, 0.16);
        put("APRON", "a plain natural canvas bib apron", "the chest of the apron", "worn by a barista behind a counter, face not shown", 0.26, 0.26);
        put("TOTE", "a plain natural cotton tote bag", "the front of the bag", "carried over a person's shoulder on a city street, face not shown", 0.3, 0.36);
        put("SHOPPING_BAG", "a plain white paper shopping bag with twisted handles", "the front of the bag", "on a boutique counter", 0.34, 0.4);
        put("MUG", "a plain white glossy ceramic 11oz mug, handle on the right", "the side of the mug facing the camera", "on a kitchen table beside a book, morning light", 0.3, 0.3);
        put("TUMBLER", "a plain white stainless steel tumbler with a lid", "the side facing the camera", "on a car's centre console or a desk", 0.2, 0.4);
        put("BOTTLE", "a plain white aluminium water bottle", "the side facing the camera", "on a gym bench beside a towel", 0.16, 0.42);
        put("CUP_SLEEVE", "a plain kraft paper cup sleeve on a white takeaway cup", "the sleeve", "held in a hand outside a cafe", 0.24, 0.18);
        put("TISSUE", "a sheet of plain white tissue paper folded in an open gift box", "the tissue sheet", "on a table with ribbon beside it", 0.5, 0.4);
        put("MAILER_BOX", "a plain white corrugated mailer box, closed", "the lid", "on a doorstep", 0.44, 0.3);
        put("STANDUP_BANNER", "a plain white roll-up banner on its stand", "the banner face", "at an exhibition stand in a bright hall", 0.18, 0.78);
        put("VINYL_BANNER", "a plain white vinyl banner with eyelets", "the banner face", "hung on railings outside a shop", 0.7, 0.28);
        put("A_FRAME", "a plain white A-frame pavement sign", "the front board", "on a pavement outside a cafe", 0.3, 0.5);
        put("WINDOW_DECAL", "a large clear shop window", "the centre of the glass", "seen from the street, a shop interior softly blurred behind", 0.4, 0.4);
        put("TABLECLOTH", "a plain white fitted trade show tablecloth over a table", "the front drop of the cloth", "at an exhibition hall", 0.5, 0.3);
        put("PEN", "a plain glossy black metal ballpoint pen with a rubber grip, lying horizontally", "the barrel above the grip", "on an open notebook on a desk", 0.4, 0.06);
        put("KEYCHAIN", "a plain clear acrylic keychain charm on a silver split ring", "the face of the charm", "hanging from a set of keys on a wooden table", 0.26, 0.26);
        put("BRAND_BOOK_PRINTED", "a plain white closed A4 hardback book", "the front cover", "on a design studio table", 0.34, 0.6);
    }

    private static void put(String kind, String subject, String surface, String context, double w, double h) {
        PRODUCTS.put(kind, new Product(subject, surface, context, w, h));
    }

    private static final String SUFFIX = " The printable surface (%s) is completely blank: no text, no logo, no pattern, no watermark. "
        + "Photorealistic commercial product photography, sharp focus, natural soft shadows, true-to-life colours, high resolution.";

    /** The default prompt for a kind and scene. */
    public static String prompt(String assetKind, String scene, String fallbackLabel) {
        Product p = product(assetKind, fallbackLabel);
        String shot = switch (scene == null ? "studio" : scene) {
            case "context" -> "A lifestyle photo of " + p.subject() + ", " + p.context() + ".";
            case "detail" -> "A three-quarter angled close-up photo of " + p.subject()
                + ", shallow depth of field, on a neutral surface.";
            default -> "A studio product photo of " + p.subject()
                + ", shot straight on and centred, on a seamless light grey backdrop, even lighting.";
        };
        return shot + String.format(Locale.ROOT, SUFFIX, p.surface());
    }

    public static boolean known(String assetKind) {
        return assetKind != null && PRODUCTS.containsKey(assetKind.toUpperCase(Locale.ROOT));
    }

    static Product product(String assetKind, String fallbackLabel) {
        Product p = assetKind == null ? null : PRODUCTS.get(assetKind.toUpperCase(Locale.ROOT));
        if (p != null) return p;
        String name = fallbackLabel == null || fallbackLabel.isBlank()
            ? (assetKind == null ? "product" : assetKind.toLowerCase(Locale.ROOT).replace('_', ' '))
            : fallbackLabel.toLowerCase(Locale.ROOT);
        return new Product("a plain white " + name, "its front", "in an everyday setting where it is used", 0.4, 0.4);
    }

    /** A centred starting print area for a new photo; the admin moves it onto the product. */
    public static Map<String, Object> guessArea(String assetKind, int width, int height) {
        Product p = product(assetKind, null);
        double w = Math.round(width * p.areaW());
        double h = Math.round(height * p.areaH());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", Math.round((width - w) / 2));
        m.put("y", Math.round((height - h) / 2));
        m.put("w", (long) w);
        m.put("h", (long) h);
        return m;
    }
}
