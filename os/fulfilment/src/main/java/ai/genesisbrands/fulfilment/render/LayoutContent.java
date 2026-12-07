package ai.genesisbrands.fulfilment.render;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The content JSON an asset agent returns for a layout's slots, read defensively: every field
 * is optional, lengths are capped, and unknown fields are ignored. The model chooses copy and
 * arrangement (variant, background role, motif); it never supplies markup, except icon SVG,
 * which {@link SvgSanitizer} cleans.
 */
public record LayoutContent(String variant, String headline, String subhead, String body, String cta,
                            Contact contact, List<Item> items, String background, String accent,
                            String motif, double motifScale, boolean showLogo, List<Icon> icons,
                            String rationale, double logoScale) {

    /** Contact lines; any may be null. */
    public record Contact(String name, String title, String phone, String email, String web, String address) {
        public boolean isEmpty() {
            return name == null && title == null && phone == null && email == null && web == null && address == null;
        }
    }

    /** A list row: a menu dish, an invoice line, a feature. */
    public record Item(String label, String value, String detail) {}

    /** A named icon drawn by the model. */
    public record Icon(String name, String svg) {}

    /** The logo's size against the layout's own (1); the composer keeps it inside its area. */
    public static final double MIN_LOGO_SCALE = 0.6, MAX_LOGO_SCALE = 2.2;

    /** A bracketed stand-in such as "[Surname]" or "[phone]": never printed. */
    private static final java.util.regex.Pattern BRACKETED = java.util.regex.Pattern.compile("\\s*\\[[^\\]\\n]{1,40}\\]");
    /** A date left as its format ("Roasted: DD.MM.YY"): the whole line is a stand-in, so it is dropped. */
    private static final java.util.regex.Pattern DATE_FORMAT = java.util.regex.Pattern.compile(
        "(?i)\\b(?:dd|mm|yy|yyyy)(?:[./-](?:dd|mm|yy|yyyy)){1,2}\\b");

    /**
     * A contact detail the designer made up: an example or "yourbrand" address, a phone of one
     * repeated digit or X's. A stand-in is never printed; the line is left off instead.
     */
    private static final java.util.regex.Pattern STAND_IN_CONTACT = java.util.regex.Pattern.compile(
        "(?i)(\\b(your|my)(brand|company|business|domain|name|email|website)\\b|@(example|email|domain|company)\\.|"
            + "\\bexample\\.(com|org|net|co)\\b|\\b(name|you)@|x{3,})");

    static String realContact(String v) {
        return v == null || STAND_IN_CONTACT.matcher(v).find() ? null : v;
    }

    /** A phone whose digits after the country code are one digit repeated ("+44 0000 000000") is a stand-in. */
    static String realPhone(String v) {
        v = realContact(v);
        if (v == null) return null;
        String digits = v.replaceAll("\\D", "");
        if (digits.length() < 6) return v;
        String rest = digits.substring(2);
        return rest.chars().distinct().count() <= 1 || rest.contains("1234567") ? null : v;
    }

    public static final List<String> MOTIFS = List.of("none", "dots", "stripes", "grid", "waves", "chevrons", "circles", "corner");

    /** Fields only a designer writes; a product laid out from the brand alone has none of them. */
    static final List<String> DESIGN_KEYS = List.of("variant", "headline", "subhead", "body", "cta", "contact",
        "items", "rationale", "faces", "panels", "icons");

    /** True when the map holds content a designer wrote, so empty fields stay empty. */
    public static boolean designed(Map<String, Object> m) {
        return m != null && DESIGN_KEYS.stream().anyMatch(m::containsKey);
    }

    /** Reads the content map; never throws. */
    @SuppressWarnings("unchecked")
    public static LayoutContent from(Map<String, Object> m) {
        if (m == null) m = Map.of();
        Contact contact = null;
        if (m.get("contact") instanceof Map<?, ?> c) {
            Map<String, Object> cm = (Map<String, Object>) c;
            contact = new Contact(s(cm, "name", 80), s(cm, "title", 80), realPhone(s(cm, "phone", 40)),
                realContact(s(cm, "email", 80)), realContact(s(cm, "web", 80)), realContact(s(cm, "address", 200)));
            if (contact.isEmpty()) contact = null;
        }
        List<Item> items = new ArrayList<>();
        if (m.get("items") instanceof List<?> list) {
            for (Object o : list) {
                if (items.size() >= 16) break;
                if (o instanceof Map<?, ?> im) {
                    Map<String, Object> mm = (Map<String, Object>) im;
                    String label = s(mm, "label", 80);
                    if (label != null) items.add(new Item(label, s(mm, "value", 40), s(mm, "detail", 160)));
                } else if (o != null && !o.toString().isBlank()) {
                    items.add(new Item(clip(o.toString(), 80), null, null));
                }
            }
        }
        List<Icon> icons = new ArrayList<>();
        if (m.get("icons") instanceof List<?> list) {
            for (Object o : list) {
                if (icons.size() >= 24) break;
                if (o instanceof Map<?, ?> im) {
                    String svg = SvgSanitizer.sanitize(im.get("svg") == null ? null : im.get("svg").toString());
                    if (svg != null) icons.add(new Icon(s((Map<String, Object>) im, "name", 40), svg));
                }
            }
        }
        String motif = s(m, "motif", 20);
        if (motif != null && !MOTIFS.contains(motif.toLowerCase())) motif = "none";
        double scale = m.get("motifScale") instanceof Number n ? n.doubleValue() : 1.0;
        Object showLogo = m.get("showLogo");
        double logoScale = m.get("logoScale") instanceof Number n ? n.doubleValue() : 1.0;
        return new LayoutContent(s(m, "variant", 40), s(m, "headline", 140), s(m, "subhead", 200),
            s(m, "body", 1400), s(m, "cta", 80), contact, List.copyOf(items), s(m, "background", 20),
            s(m, "accent", 20), motif == null ? null : motif.toLowerCase(), Math.max(0.4, Math.min(3.0, scale)),
            !(showLogo instanceof Boolean b) || b, List.copyOf(icons), s(m, "rationale", 600),
            Math.max(MIN_LOGO_SCALE, Math.min(MAX_LOGO_SCALE, logoScale)));
    }

    /** A plain map again, for storage and for showing the model its previous version. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        put(m, "variant", variant);
        put(m, "headline", headline);
        put(m, "subhead", subhead);
        put(m, "body", body);
        put(m, "cta", cta);
        if (contact != null) {
            Map<String, Object> c = new LinkedHashMap<>();
            put(c, "name", contact.name());
            put(c, "title", contact.title());
            put(c, "phone", contact.phone());
            put(c, "email", contact.email());
            put(c, "web", contact.web());
            put(c, "address", contact.address());
            m.put("contact", c);
        }
        if (!items.isEmpty()) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Item i : items) {
                Map<String, Object> im = new LinkedHashMap<>();
                put(im, "label", i.label());
                put(im, "value", i.value());
                put(im, "detail", i.detail());
                list.add(im);
            }
            m.put("items", list);
        }
        put(m, "background", background);
        put(m, "accent", accent);
        put(m, "motif", motif);
        m.put("motifScale", motifScale);
        m.put("showLogo", showLogo);
        if (logoScale != 1.0) m.put("logoScale", logoScale);
        if (!icons.isEmpty()) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (Icon i : icons) {
                Map<String, Object> im = new LinkedHashMap<>();
                put(im, "name", i.name());
                im.put("svg", i.svg());
                list.add(im);
            }
            m.put("icons", list);
        }
        put(m, "rationale", rationale);
        return m;
    }

    private static void put(Map<String, Object> m, String k, Object v) {
        if (v != null) m.put(k, v);
    }

    private static String s(Map<String, Object> m, String k, int max) {
        Object v = m.get(k);
        if (v == null) return null;
        String str = BRACKETED.matcher(v.toString()).replaceAll("").trim();
        if (DATE_FORMAT.matcher(str).find()) return null;
        return str.isEmpty() ? null : clip(str, max);
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max).trim() + "…";
    }
}
