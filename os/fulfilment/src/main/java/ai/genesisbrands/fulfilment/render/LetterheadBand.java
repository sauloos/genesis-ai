package ai.genesisbrands.fulfilment.render;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The letterhead's two bands, laid out once and used three ways: on the print page around an
 * empty middle ({@link LayoutComposer}), as the standalone header and footer pictures, and as the
 * text a Word template carries ({@link DocxWriter}). Only the header (logo, name, descriptor, an
 * accent rule) and the footer (real contact lines) are ever drawn; the body is blank paper.
 * <p>
 * Sizes are millimetres from the page edge and include the page's safe inset, so the header
 * reaches {@value #HEADER_MM} mm down the page and the footer {@value #FOOTER_MM} mm up it.
 */
final class LetterheadBand {

    static final double PAGE_W_MM = 210;
    static final double INSET_MM = 12;
    static final double HEADER_MM = 31;
    static final double FOOTER_MM = 23;
    /** The footer's own height above the bottom inset. */
    static final double FOOTER_BLOCK_MM = FOOTER_MM - INSET_MM;
    static final double LOGO_MM = 13;
    static final double LOGO_MAX_W_MM = 60;

    private LetterheadBand() {}

    /** True for the letterhead kind however the catalogue spells it ({@code letterhead}, {@code LETTERHEAD}). */
    static boolean is(String kind) {
        return kind != null && "letterhead".equals(kind.trim().toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    /** What the bands say: the name, a descriptor that adds something to it, and the footer's lines. */
    record Text(String name, String descriptor, List<String> footerLines) {}

    static Text textOf(BrandTokens t, LayoutContent.Contact c) {
        String tagline = t.tagline() == null || t.tagline().isBlank() ? null : t.tagline();
        if (tagline != null && sharesWord(t.name(), tagline)) tagline = null;
        List<String> lines = new ArrayList<>();
        if (c != null) {
            String address = LayoutContent.realContact(c.address());
            if (address != null) lines.add(address.replaceAll("\\s*\\n\\s*", ", "));
            String rest = Stream.of(LayoutContent.realPhone(c.phone()), LayoutContent.realContact(c.email()),
                    LayoutContent.realContact(c.web()))
                .filter(s -> s != null && !s.isBlank()).collect(Collectors.joining("  ·  "));
            if (!rest.isEmpty()) lines.add(rest);
        }
        return new Text(t.name(), tagline, List.copyOf(lines));
    }

    /** True when the descriptor repeats a word of the name, which reads as saying the name twice. */
    static boolean sharesWord(String name, String other) {
        if (name == null || other == null) return false;
        Set<String> a = words(name);
        for (String w : words(other)) if (a.contains(w)) return true;
        return false;
    }

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        for (String w : s.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) if (w.length() >= 3) out.add(w);
        return out;
    }

    /** The accent rule's colour: the brand primary, unless it is too pale to see on white. */
    static String ruleColour(BrandTokens t) {
        return Colours.contrast("#ffffff", t.primary()) >= 2.2 ? t.primary() : t.neutral();
    }

    /** The name's colour: the primary when it reads on white, else the neutral ink. */
    static String nameColour(BrandTokens t) {
        return Colours.contrast("#ffffff", t.primary()) >= 4.5 ? t.primary() : t.neutral();
    }

    static String css() {
        return "header.lh{display:flex;align-items:center;justify-content:space-between;gap:8mm;height:" + LayoutComposer.mm(HEADER_MM - INSET_MM)
            + ";padding-bottom:3mm;border-bottom:.35mm solid var(--rule)}"
            + "header.lh .logo{height:" + LayoutComposer.mm(LOGO_MM) + ";max-width:" + LayoutComposer.mm(LOGO_MAX_W_MM) + ";display:flex;align-items:center}"
            + "header.lh .logo svg,header.lh .logo img{display:block;height:100%;width:auto;max-width:100%;object-fit:contain}"
            + ".lh .id{text-align:right;min-width:0}"
            + ".lh .nm{font-family:var(--hf);font-weight:700;font-size:13pt;line-height:1.15;color:var(--nm)}"
            + ".lh .ds{font-family:var(--bf);font-size:8pt;line-height:1.3;margin-top:.8mm;color:var(--ink);opacity:.75}"
            + "footer.lf{display:block;opacity:1;margin-top:0;height:" + LayoutComposer.mm(FOOTER_BLOCK_MM) + ";overflow:hidden;border-top:.3mm solid var(--rule);padding-top:2.5mm;"
            + "font-family:var(--bf);font-size:7.5pt;line-height:1.5;color:var(--ink)}"
            + ".lh-gap{flex:1 1 auto}";
    }

    static String vars(BrandTokens t, String ink) {
        return "--rule:" + ruleColour(t) + ";--nm:" + nameColour(t) + ";--ink:" + ink
            + ";--hf:'" + t.headingFont() + "',Georgia,'Times New Roman',serif"
            + ";--bf:'" + t.bodyFont() + "',system-ui,-apple-system,'Helvetica Neue',Arial,sans-serif";
    }

    static String header(BrandTokens t, Text x) {
        StringBuilder h = new StringBuilder("<header class=\"lh\">");
        if (t.hasLogo()) h.append("<div class=\"logo\">").append(LayoutComposer.logoInner(t)).append("</div>");
        else h.append("<div></div>");
        h.append("<div class=\"id\"><div class=\"nm\">").append(LayoutComposer.esc(x.name())).append("</div>");
        if (x.descriptor() != null) h.append("<div class=\"ds\">").append(LayoutComposer.esc(x.descriptor())).append("</div>");
        return h.append("</div></header>").toString();
    }

    static String footer(Text x) {
        StringBuilder h = new StringBuilder("<footer class=\"lf\">");
        for (String line : x.footerLines()) h.append("<div>").append(LayoutComposer.esc(line)).append("</div>");
        return h.append("</footer>").toString();
    }

    /** One band as a page of its own, 210 mm wide with a transparent ground, for the header and footer pictures. */
    static String standalone(BrandTokens t, Text x, boolean header, boolean webFonts) {
        double h = header ? HEADER_MM : FOOTER_MM;
        StringBuilder s = new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
            .append(LayoutComposer.esc(t.name())).append("</title>");
        if (webFonts) s.append(LayoutComposer.fontLink(t));
        s.append("<style>:root{").append(vars(t, t.neutral())).append("}*{box-sizing:border-box;margin:0;padding:0}")
            .append("html,body{width:").append(LayoutComposer.mm(PAGE_W_MM)).append(";height:").append(LayoutComposer.mm(h))
            .append(";background:transparent;overflow:hidden;-webkit-print-color-adjust:exact;print-color-adjust:exact}")
            .append("body{padding:").append(header ? LayoutComposer.mm(INSET_MM) + " " + LayoutComposer.mm(INSET_MM) + " 0"
                : "0 " + LayoutComposer.mm(INSET_MM) + " " + LayoutComposer.mm(INSET_MM)).append("}")
            .append(css()).append("</style></head><body>")
            .append(header ? header(t, x) : footer(x)).append("</body></html>");
        return s.toString();
    }

    /** The page's HTML for the composer: header, the empty middle, footer. */
    static void page(StringBuilder h, BrandTokens t, LayoutContent.Contact contact) {
        Text x = textOf(t, contact);
        h.append(header(t, x)).append("<div class=\"lh-gap\"></div>").append(footer(x));
    }

    // ---- SVG ---------------------------------------------------------------------------------

    /** {@code aspect} is the logo's width over its height, or 0 with no logo. */
    static String svg(BrandTokens t, Text x, boolean header, double aspect) {
        double h = header ? HEADER_MM : FOOTER_MM;
        String hf = LayoutComposer.esc("'" + t.headingFont() + "',Georgia,'Times New Roman',serif");
        String bf = LayoutComposer.esc("'" + t.bodyFont() + "',Helvetica,Arial,sans-serif");
        String right = LayoutComposer.fmt(PAGE_W_MM - INSET_MM);
        StringBuilder s = new StringBuilder("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" width=\"")
            .append(LayoutComposer.fmt(PAGE_W_MM)).append("mm\" height=\"").append(LayoutComposer.fmt(h)).append("mm\" viewBox=\"0 0 ")
            .append(LayoutComposer.fmt(PAGE_W_MM)).append(' ').append(LayoutComposer.fmt(h)).append("\">");
        if (header) {
            double ruleY = HEADER_MM - 0.35;
            String uri = LayoutComposer.logoUri(t);
            if (uri != null && aspect > 0) {
                double w = Math.min(LOGO_MAX_W_MM, LOGO_MM * aspect), lh = w / aspect;
                double top = INSET_MM + (HEADER_MM - INSET_MM - 3 - lh) / 2;
                s.append("<image x=\"").append(LayoutComposer.fmt(INSET_MM)).append("\" y=\"").append(LayoutComposer.fmt(top))
                    .append("\" width=\"").append(LayoutComposer.fmt(w)).append("\" height=\"").append(LayoutComposer.fmt(lh))
                    .append("\" preserveAspectRatio=\"xMinYMid meet\" href=\"").append(uri)
                    .append("\" xlink:href=\"").append(uri).append("\"/>");
            }
            double nameY = x.descriptor() == null ? INSET_MM + 9.2 : INSET_MM + 7.4;
            s.append("<text x=\"").append(right).append("\" y=\"").append(LayoutComposer.fmt(nameY))
                .append("\" text-anchor=\"end\" font-family=\"").append(hf).append("\" font-weight=\"700\" font-size=\"4.6\" fill=\"")
                .append(nameColour(t)).append("\">").append(LayoutComposer.esc(x.name())).append("</text>");
            if (x.descriptor() != null) {
                s.append("<text x=\"").append(right).append("\" y=\"").append(LayoutComposer.fmt(nameY + 4.6))
                    .append("\" text-anchor=\"end\" font-family=\"").append(bf).append("\" font-size=\"2.8\" fill=\"")
                    .append(t.neutral()).append("\" fill-opacity=\".75\">").append(LayoutComposer.esc(x.descriptor())).append("</text>");
            }
            s.append("<rect x=\"").append(LayoutComposer.fmt(INSET_MM)).append("\" y=\"").append(LayoutComposer.fmt(ruleY))
                .append("\" width=\"").append(LayoutComposer.fmt(PAGE_W_MM - 2 * INSET_MM)).append("\" height=\".35\" fill=\"")
                .append(ruleColour(t)).append("\"/>");
        } else {
            s.append("<rect x=\"").append(LayoutComposer.fmt(INSET_MM)).append("\" y=\"0\" width=\"")
                .append(LayoutComposer.fmt(PAGE_W_MM - 2 * INSET_MM)).append("\" height=\".3\" fill=\"").append(ruleColour(t)).append("\"/>");
            double y = 2.8 + 2.5 + 2.0;
            for (String line : x.footerLines()) {
                s.append("<text x=\"").append(LayoutComposer.fmt(INSET_MM)).append("\" y=\"").append(LayoutComposer.fmt(y))
                    .append("\" font-family=\"").append(bf).append("\" font-size=\"2.65\" fill=\"").append(t.neutral()).append("\">")
                    .append(LayoutComposer.esc(line)).append("</text>");
                y += 4;
            }
        }
        return s.append("</svg>").toString();
    }
}
