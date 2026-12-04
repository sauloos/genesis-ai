package ai.genesisbrands.fulfilment.render;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * Builds the self-contained HTML page for one layout: the fixed template of a {@link LayoutFamily}
 * variant, filled with the brand's tokens and the model's {@link LayoutContent}.
 * <p>
 * Geometry comes from {@link PageGeometry}: backgrounds and colour panels fill the bleed, text and
 * logos stay inside the safe area, and crop marks are an SVG overlay in the slug. Type is sized in
 * container-query units of the safe area ({@code cqmin}), with a floor of {@value #MIN_TEXT_MM} mm
 * so nothing prints too small to read. Every piece of copy is HTML-escaped; colours and fonts are
 * validated by {@link BrandTokens}. The page needs no JavaScript and loads nothing except, when
 * enabled, Google Fonts.
 */
public final class LayoutComposer {

    /** Smallest printed text size. 2.2 mm is about 6.2 pt, the usual floor for legible small print. */
    static final double MIN_TEXT_MM = 2.2;

    /** Content variant for a deliberately empty panel: the background and nothing else. */
    public static final String BLANK = "blank";

    private LayoutComposer() {}

    /** Everything one composition needs. */
    public record Composition(PrintSpec spec, PageGeometry geometry, LayoutFamily family, BrandTokens brand,
                              LayoutContent content, boolean proof, boolean webFonts, String label,
                              Decoration decoration) {
        public Composition {
            if (decoration == null) decoration = Decoration.PRINT;
        }

        public Composition(PrintSpec spec, PageGeometry geometry, LayoutFamily family, BrandTokens brand,
                           LayoutContent content, boolean proof, boolean webFonts, String label) {
            this(spec, geometry, family, brand, content, proof, webFonts, label, Decoration.PRINT);
        }
    }

    public static String compose(Composition k) {
        PageGeometry g = k.geometry();
        BrandTokens t = k.brand();
        LayoutContent c = k.content();
        LayoutFamily family = k.family();
        String variant = family.variantOr(c.variant());
        boolean transparent = k.spec().transparent();

        String bg = t.colour(c.background() != null ? c.background() : defaultBackground(family));
        String ink = Colours.inkOn(bg, t.neutral());
        String headColour = Colours.contrast(bg, t.primary()) >= 3 ? t.primary() : ink;
        String accent = t.colour(c.accent() != null ? c.accent() : "accent");
        if (Colours.contrast(accent, bg) < 1.5) accent = headColour;
        String panel = t.primary().equals(bg) ? t.secondary() : t.primary();
        String panelInk = Colours.inkOn(panel, t.paper());

        StringBuilder h = new StringBuilder(16_000);
        h.append("<!doctype html><html><head><meta charset=\"utf-8\"><title>").append(esc(k.label())).append("</title>");
        if (k.webFonts()) h.append(fontLink(t));
        h.append("<style>").append(css(k, bg, ink, headColour, accent, panel, panelInk, transparent)).append("</style></head><body>");
        h.append(k.decoration().embroidery() ? "<div class=\"page emb\">" : "<div class=\"page\">");

        // Bleed layer: background, motif and colour panels run to the bleed edge.
        h.append("<div class=\"bleed\">");
        if (BLANK.equals(c.variant())) {
            // A folded panel left empty on purpose: background only.
            h.append("</div>");
            if (g.marks()) h.append(cropMarks(g));
            if (k.proof()) h.append(proofOverlay(k));
            h.append("</div></body></html>");
            return h.toString();
        }
        if (family == LayoutFamily.PATTERN) {
            h.append(patternLayer(k, variant));
        } else {
            String motif = c.motif() == null ? "none" : c.motif();
            if (!"none".equals(motif) && !transparent) {
                h.append("<div class=\"motif\">")
                    .append(motifSvg(motif, g.trimW() + 2 * g.bleed(), g.trimH() + 2 * g.bleed(),
                        Colours.contrast(bg, t.secondary()) > 1.2 ? t.secondary() : t.accent(), 0.18, c.motifScale(), "m"))
                    .append("</div>");
            }
            h.append(panels(k, family, variant));
        }

        // The safe area is the size container, and a container query cannot restyle the container
        // itself, so its shape is a class instead. "landscape" turns a split poster sideways (the
        // panel behind it, from panels(), uses the same test); "wide" is a strip such as a cap front,
        // where a logo and a line sit side by side.
        double aspect = safeAspect(g);
        h.append("<div class=\"trim\"><div class=\"safe ").append(family.name().toLowerCase(Locale.ROOT))
            .append(aspect > LANDSCAPE ? " landscape" : "")
            .append(aspect > WIDE ? " wide" : "")
            .append(" v-").append(variant).append("\">");
        switch (family) {
            case CARD -> card(h, k, variant);
            case DOCUMENT -> document(h, k, variant);
            case POSTER -> poster(h, k, variant);
            case MARK -> mark(h, k, variant);
            case SHEET -> sheet(h, k, variant);
            case PATTERN -> { }
        }
        h.append("</div></div></div>");

        if (g.marks()) h.append(cropMarks(g));
        if (k.proof()) h.append(proofOverlay(k));
        h.append("</div></body></html>");
        return h.toString();
    }

    static String defaultBackground(LayoutFamily f) {
        return switch (f) {
            case POSTER, PATTERN -> "primary";
            default -> "paper";
        };
    }

    // ---- CSS -------------------------------------------------------------------------------

    private static String css(Composition k, String bg, String ink, String head, String accent,
                              String panel, String panelInk, boolean transparent) {
        PageGeometry g = k.geometry();
        BrandTokens t = k.brand();
        PageGeometry.Rect b = g.bleedBox();
        StringBuilder s = new StringBuilder(6000);
        s.append("@page{size:").append(mm(g.pageW())).append(' ').append(mm(g.pageH())).append(";margin:0}");
        s.append(":root{--bg:").append(bg).append(";--ink:").append(ink).append(";--head:").append(head)
            .append(";--accent:").append(accent).append(";--primary:").append(t.primary())
            .append(";--secondary:").append(t.secondary()).append(";--neutral:").append(t.neutral())
            .append(";--paper:").append(t.paper()).append(";--panel:").append(panel).append(";--panel-ink:").append(panelInk)
            .append(";--hf:'").append(t.headingFont()).append("',Georgia,'Times New Roman',serif")
            .append(";--bf:'").append(t.bodyFont()).append("',system-ui,-apple-system,'Helvetica Neue',Arial,sans-serif")
            .append(";--min:").append(mm(Math.max(MIN_TEXT_MM, k.decoration().minTextMm()))).append("}");
        s.append("*{box-sizing:border-box;margin:0;padding:0}");
        s.append("html,body{width:").append(mm(g.pageW())).append(";height:").append(mm(g.pageH()))
            .append(";overflow:hidden;background:").append(transparent || !g.marks() ? "transparent" : "#ffffff")
            .append(";-webkit-print-color-adjust:exact;print-color-adjust:exact}");
        s.append(".page{position:relative;width:").append(mm(g.pageW())).append(";height:").append(mm(g.pageH())).append(";overflow:hidden}");
        s.append(".bleed{position:absolute;left:").append(mm(b.x())).append(";top:").append(mm(b.y()))
            .append(";width:").append(mm(b.w())).append(";height:").append(mm(b.h())).append(";overflow:hidden;background:")
            .append(transparent ? "transparent" : "var(--bg)").append(";color:var(--ink);font-family:var(--bf)")
            .append(k.spec().circle() ? ";border-radius:50%" : "").append("}");
        s.append(".motif,.pattern{position:absolute;inset:0}.motif svg,.pattern svg{display:block;width:100%;height:100%}");
        s.append(".panelfill{position:absolute;background:var(--panel)}");
        s.append(".trim{position:absolute;left:").append(mm(g.bleed())).append(";top:").append(mm(g.bleed()))
            .append(";width:").append(mm(g.trimW())).append(";height:").append(mm(g.trimH())).append("}");
        s.append(".safe{position:absolute;inset:").append(mm(g.safe())).append(";container-type:size;display:flex;flex-direction:column}");
        // Type scale, in units of the safe area's short side, never below the print floor.
        s.append(".hl{font-family:var(--hf);font-weight:700;line-height:1.05;color:var(--head);letter-spacing:-0.01em;font-size:max(var(--min),9cqmin)}");
        s.append(".sh{font-family:var(--bf);font-weight:600;line-height:1.25;font-size:max(var(--min),4.6cqmin);opacity:.92}");
        s.append(".tx{font-size:max(var(--min),3.4cqmin);line-height:1.45}.tx p+p{margin-top:.6em}");
        s.append(".ct{font-size:max(var(--min),3cqmin);line-height:1.45}.ct .n{font-family:var(--hf);font-weight:700;font-size:1.35em;color:var(--head)}");
        s.append(".ct .t{opacity:.8;margin-bottom:.4em}");
        s.append(".cta{display:inline-block;align-self:flex-start;background:var(--accent);color:").append("var(--cta-ink)")
            .append(";font-weight:700;font-size:max(var(--min),4cqmin);padding:.45em 1em;border-radius:.3em}");
        s.append(":root{--cta-ink:").append(Colours.inkOn(accent, t.paper())).append("}");
        s.append(".logo{display:flex;align-items:center}.logo svg,.logo img{display:block;height:100%;width:auto;max-width:100%;object-fit:contain}");
        s.append(".wm{font-family:var(--hf);font-weight:700;color:var(--head);white-space:nowrap;line-height:1}");
        s.append(".items{list-style:none;display:flex;flex-direction:column;gap:.5em;font-size:max(var(--min),3.3cqmin)}");
        s.append(".items li{display:flex;gap:1em;justify-content:space-between;border-bottom:.08em solid color-mix(in srgb,var(--ink) 18%,transparent);padding-bottom:.35em}");
        s.append(".items .l{font-weight:600}.items .d{display:block;font-weight:400;opacity:.75;font-size:.85em}.items .v{font-weight:700;white-space:nowrap}");
        s.append(".rule{height:max(.4mm,.5cqmin);background:var(--accent);width:18cqmin}");
        s.append(".grow{flex:1 1 auto}");
        // Card
        s.append(".card{gap:3cqmin}.card.v-centered{align-items:center;justify-content:center;text-align:center}");
        s.append(".card.v-centered .logo{height:30cqmin;justify-content:center}.card .hl{font-size:max(var(--min),10cqmin)}");
        s.append(".card.v-minimal{justify-content:space-between}.card.v-minimal .logo{height:24cqmin}");
        s.append(".card.v-split,.card.v-edge{flex-direction:row;align-items:stretch;gap:0}");
        s.append(".card .side{flex:0 0 42%;display:flex;align-items:center;justify-content:center;padding:4cqmin}");
        s.append(".card.v-split .side{color:var(--panel-ink)}.card.v-split .side .logo{height:46cqmin}");
        s.append(".card.v-split .side .wm{color:var(--panel-ink)}");
        s.append(".card .main{flex:1 1 auto;display:flex;flex-direction:column;justify-content:center;gap:2.5cqmin;padding-left:5cqmin}");
        s.append(".card.v-edge .main{padding-left:0}.card.v-edge .logo{height:22cqmin}");
        // Document
        s.append(".document{gap:3cqmin}.document header{display:flex;justify-content:space-between;align-items:flex-start;gap:4cqmin}");
        s.append(".document header .logo{height:9cqmin}.document header .ct{text-align:right;font-size:max(var(--min),1.9cqmin)}");
        s.append(".document .hl{font-size:max(var(--min),5.4cqmin);margin-top:4cqmin}.document .sh{font-size:max(var(--min),2.8cqmin)}");
        s.append(".document .tx,.document .items{font-size:max(var(--min),2.2cqmin)}");
        s.append(".document footer{margin-top:auto;padding-top:2cqmin;border-top:.3mm solid var(--accent);font-size:max(var(--min),1.7cqmin);display:flex;justify-content:space-between;gap:3cqmin;opacity:.85}");
        s.append(".document.v-banded header{color:var(--panel-ink)}.document.v-banded header .ct,.document.v-banded header .wm{color:var(--panel-ink)}");
        s.append(".document.v-sidebar{padding-left:30%}.document.v-sidebar header{position:absolute;left:0;top:0;width:24%;flex-direction:column;color:var(--panel-ink)}");
        s.append(".document.v-sidebar header .ct{text-align:left}.document.v-sidebar header .wm{color:var(--panel-ink);white-space:normal}");
        s.append(".document.v-sidebar .hl{margin-top:0}");
        // Poster
        s.append(".poster{gap:3.2cqmin}.poster .logo{height:13cqmin}.poster .hl{font-size:max(var(--min),12cqmin)}");
        s.append(".poster.v-centered{align-items:center;justify-content:center;text-align:center}.poster.v-centered .cta{align-self:center}");
        s.append(".poster.v-centered .logo{justify-content:center}");
        s.append(".poster footer{margin-top:auto}.poster.v-centered footer{margin-top:3cqmin}");
        s.append(".poster.v-split{gap:0}.poster.v-split .a,.poster.v-split .b{display:flex;flex-direction:column;gap:3cqmin;padding:3cqmin}");
        s.append(".poster.v-split .a{flex:0 0 45%;justify-content:center;color:var(--panel-ink)}.poster.v-split .a .hl{color:var(--panel-ink)}");
        s.append(".poster.v-split .b{flex:1 1 auto;justify-content:center}");
        s.append(".poster.landscape.v-split{flex-direction:row}.poster.landscape .hl{font-size:max(var(--min),11cqmin)}");
        // Mark
        s.append(".mark{align-items:center;justify-content:center;text-align:center;gap:4cqmin}");
        s.append(".mark.v-logo .logo{height:88cqmin;justify-content:center}.mark.v-logo-and-wordmark .logo{height:56cqmin;justify-content:center}");
        s.append(".mark .wm{font-size:var(--wm-size)}.mark .tag{font-size:max(var(--min),5cqmin);letter-spacing:.18em;text-transform:uppercase;color:var(--head)}");
        s.append(".badge{width:92cqmin;height:92cqmin;border-radius:50%;border:2.4cqmin solid var(--head);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:2cqmin;padding:10cqmin}");
        s.append(".badge .logo{height:30cqmin}.badge .wm{font-size:var(--badge-size);white-space:normal}");
        // Logo and tagline, no name: stacked, or side by side on a wide strip (a cap front).
        s.append(".mark.v-logo-and-tagline .logo{height:58cqmin;justify-content:center}.mark.v-logo-and-tagline .tag{max-width:100%}");
        s.append(".mark.wide.v-logo-and-tagline{flex-direction:row;gap:6cqmin}");
        s.append(".mark.wide.v-logo-and-tagline .logo{height:86cqmin;flex:0 1 auto;min-width:0}.mark.wide.v-logo-and-tagline .tag{text-align:left;max-width:58%}");
        // Stitched: thread cannot hold hairlines or tight tracking.
        s.append(".emb .badge{border-width:max(1.6mm,2.4cqmin)}.emb .badge .logo{height:56cqmin}.emb .mark .tag{letter-spacing:.04em;line-height:1.1}");
        // Stitches hold only heavy strokes: thin text drops out of the satin columns.
        s.append(".emb .mark .tag,.emb .mark .wm,.emb .hl,.emb .sh{font-weight:900}");
        // Sheet
        s.append(".sheet{gap:3cqmin}.sheet .grid{display:grid;grid-template-columns:repeat(var(--cols),1fr);gap:4cqmin;flex:1 1 auto;align-content:center}");
        s.append(".sheet .cell{display:flex;flex-direction:column;align-items:center;gap:1.5cqmin;font-size:max(var(--min),2.6cqmin);color:var(--head)}");
        s.append(".sheet .cell svg{width:100%;height:auto;max-height:22cqmin;color:var(--head)}");
        s.append(".sheet .sw{width:100%;aspect-ratio:1;border-radius:1.5cqmin;border:.2mm solid color-mix(in srgb,var(--ink) 20%,transparent)}");
        s.append(".sheet.v-row .grid{grid-template-columns:repeat(var(--n),1fr)}");
        // Marks + proof
        s.append(".marks,.proof{position:absolute;inset:0;width:100%;height:100%;pointer-events:none}");
        return s.toString();
    }

    private static String fontLink(BrandTokens t) {
        List<String> fams = new ArrayList<>();
        fams.add(t.headingFont());
        if (!t.bodyFont().equals(t.headingFont())) fams.add(t.bodyFont());
        StringBuilder u = new StringBuilder("https://fonts.googleapis.com/css2?");
        for (int i = 0; i < fams.size(); i++) {
            if (i > 0) u.append('&');
            u.append("family=").append(fams.get(i).replace(' ', '+')).append(":wght@400;600;700");
        }
        u.append("&display=block");
        return "<link rel=\"stylesheet\" href=\"" + esc(u.toString()) + "\">";
    }

    // ---- Bleed panels ------------------------------------------------------------------------

    /** Safe-area width over height above which a layout is landscape (a split poster turns sideways). */
    static final double LANDSCAPE = 1.15;
    /** Safe-area width over height above which a layout is a wide strip (a cap front, a pen barrel). */
    static final double WIDE = 1.8;

    /** The safe area's width over its height; 0 when it has no height. */
    static double safeAspect(PageGeometry g) {
        double sw = g.trimW() - 2 * g.safe(), sh = g.trimH() - 2 * g.safe();
        return sh > 0 ? sw / sh : 0;
    }

    private static String panels(Composition k, LayoutFamily family, String variant) {
        PageGeometry g = k.geometry();
        double live = g.trimW() - 2 * g.safe();
        double liveH = g.trimH() - 2 * g.safe();
        // Panel edges are measured from the bleed box's top-left (0,0).
        return switch (family) {
            case CARD -> switch (variant) {
                case "split" -> panel(0, 0, g.bleed() + g.safe() + 0.42 * live, g.trimH() + 2 * g.bleed(), "var(--panel)");
                case "edge" -> panel(0, 0, g.bleed() + Math.max(g.safe() * 0.7, 0.06 * g.trimW()), g.trimH() + 2 * g.bleed(), "var(--accent)");
                default -> "";
            };
            case DOCUMENT -> switch (variant) {
                case "banded" -> panel(0, 0, g.trimW() + 2 * g.bleed(), g.bleed() + g.safe() + 0.11 * liveH + 0.4 * g.safe(), "var(--panel)");
                case "sidebar" -> panel(0, 0, g.bleed() + g.safe() + 0.27 * live, g.trimH() + 2 * g.bleed(), "var(--panel)");
                default -> "";
            };
            case POSTER -> {
                if (!"split".equals(variant)) yield "";
                boolean landscape = safeAspect(g) > LANDSCAPE;
                yield landscape
                    ? panel(0, 0, g.bleed() + g.safe() + 0.45 * live, g.trimH() + 2 * g.bleed(), "var(--panel)")
                    : panel(0, 0, g.trimW() + 2 * g.bleed(), g.bleed() + g.safe() + 0.45 * liveH, "var(--panel)");
            }
            default -> "";
        };
    }

    private static String panel(double x, double y, double w, double h, String fill) {
        return "<div class=\"panelfill\" style=\"left:" + mm(x) + ";top:" + mm(y) + ";width:" + mm(w) + ";height:" + mm(h)
            + ";background:" + fill + "\"></div>";
    }

    // ---- Families --------------------------------------------------------------------------

    private static void card(StringBuilder h, Composition k, String variant) {
        LayoutContent c = k.content();
        BrandTokens t = k.brand();
        String name = c.headline() != null ? c.headline() : t.name();
        switch (variant) {
            case "split" -> {
                h.append("<div class=\"side\">").append(logoOrWordmark(k, "7cqmin")).append("</div>");
                h.append("<div class=\"main\">");
                textBlock(h, name, c.subhead(), c.body());
                contact(h, c.contact());
                h.append("</div>");
            }
            case "edge" -> {
                h.append("<div class=\"main\">");
                if (c.showLogo()) h.append(logoOrWordmark(k, "6cqmin"));
                textBlock(h, name, c.subhead(), c.body());
                contact(h, c.contact());
                h.append("</div>");
            }
            case "minimal" -> {
                if (c.showLogo()) h.append(logoOrWordmark(k, "6cqmin"));
                h.append("<div>");
                textBlock(h, name, c.subhead(), c.body());
                contact(h, c.contact());
                h.append("</div>");
            }
            default -> {
                if (c.showLogo()) h.append(logoOrWordmark(k, "8cqmin"));
                textBlock(h, name, c.subhead(), c.body());
                contact(h, c.contact());
                if (c.cta() != null) h.append("<div class=\"cta\" style=\"align-self:center\">").append(esc(c.cta())).append("</div>");
            }
        }
    }

    private static void document(StringBuilder h, Composition k, String variant) {
        LayoutContent c = k.content();
        BrandTokens t = k.brand();
        h.append("<header>").append(logoOrWordmark(k, "4cqmin"));
        if (c.contact() != null) {
            h.append("<div class=\"ct\">");
            contactLines(h, c.contact(), true);
            h.append("</div>");
        }
        h.append("</header>");
        if (c.headline() != null) h.append("<div class=\"hl\">").append(esc(c.headline())).append("</div>");
        if (c.subhead() != null) h.append("<div class=\"sh\">").append(esc(c.subhead())).append("</div>");
        if (c.headline() != null) h.append("<div class=\"rule\"></div>");
        if (c.body() != null) h.append("<div class=\"tx\">").append(paragraphs(c.body())).append("</div>");
        items(h, c.items());
        if (c.cta() != null) h.append("<div class=\"tx\"><strong>").append(esc(c.cta())).append("</strong></div>");
        h.append("<footer><span>").append(esc(t.name())).append(t.tagline().isEmpty() ? "" : " · " + esc(t.tagline()))
            .append("</span>");
        if (c.contact() != null && c.contact().address() != null) h.append("<span>").append(esc(c.contact().address())).append("</span>");
        h.append("</footer>");
    }

    private static void poster(StringBuilder h, Composition k, String variant) {
        LayoutContent c = k.content();
        BrandTokens t = k.brand();
        String headline = c.headline() != null ? c.headline() : t.name();
        switch (variant) {
            case "split" -> {
                h.append("<div class=\"a\">");
                if (c.showLogo()) h.append(logoOrWordmark(k, "9cqmin"));
                h.append("<div class=\"hl\">").append(esc(headline)).append("</div></div><div class=\"b\">");
                if (c.subhead() != null) h.append("<div class=\"sh\">").append(esc(c.subhead())).append("</div>");
                if (c.body() != null) h.append("<div class=\"tx\">").append(paragraphs(c.body())).append("</div>");
                items(h, c.items());
                if (c.cta() != null) h.append("<div class=\"cta\">").append(esc(c.cta())).append("</div>");
                contact(h, c.contact());
                h.append("</div>");
            }
            case "headline-bottom" -> {
                if (c.showLogo()) h.append(logoOrWordmark(k, "9cqmin"));
                h.append("<div class=\"grow\"></div>");
                items(h, c.items());
                h.append("<div class=\"rule\"></div><div class=\"hl\">").append(esc(headline)).append("</div>");
                if (c.subhead() != null) h.append("<div class=\"sh\">").append(esc(c.subhead())).append("</div>");
                if (c.body() != null) h.append("<div class=\"tx\">").append(paragraphs(c.body())).append("</div>");
                if (c.cta() != null) h.append("<div class=\"cta\">").append(esc(c.cta())).append("</div>");
                footer(h, c);
            }
            default -> {
                if (c.showLogo()) h.append(logoOrWordmark(k, "9cqmin"));
                h.append("<div class=\"hl\">").append(esc(headline)).append("</div>");
                if (c.subhead() != null) h.append("<div class=\"sh\">").append(esc(c.subhead())).append("</div>");
                if (c.body() != null) h.append("<div class=\"tx\">").append(paragraphs(c.body())).append("</div>");
                items(h, c.items());
                if (c.cta() != null) h.append("<div class=\"cta\">").append(esc(c.cta())).append("</div>");
                footer(h, c);
            }
        }
    }

    private static void footer(StringBuilder h, LayoutContent c) {
        if (c.contact() == null) return;
        h.append("<footer class=\"ct\">");
        contactLines(h, c.contact(), true);
        h.append("</footer>");
    }

    private static void mark(StringBuilder h, Composition k, String variant) {
        BrandTokens t = k.brand();
        LayoutContent c = k.content();
        String word = c.headline() != null ? c.headline() : t.name();
        String tag = c.subhead() != null ? c.subhead() : null;
        // Size the wordmark to its length so it fills the width without overflowing.
        double wm = Math.min(30, 170.0 / Math.max(4, word.length()));
        h.append("<style>.mark{--wm-size:max(var(--min),").append(fmt(wm)).append("cqmin)}.badge{--badge-size:max(var(--min),")
            .append(fmt(Math.min(12, 90.0 / Math.max(4, word.length())))).append("cqmin)}</style>");
        switch (variant) {
            case "wordmark" -> {
                h.append("<div class=\"wm\">").append(esc(word)).append("</div>");
                if (tag != null) h.append("<div class=\"tag\">").append(esc(tag)).append("</div>");
            }
            case "logo-and-wordmark" -> {
                h.append(t.hasLogo() ? logo(t) : "");
                h.append("<div class=\"wm\">").append(esc(word)).append("</div>");
                if (tag != null) h.append("<div class=\"tag\">").append(esc(tag)).append("</div>");
            }
            case "logo-and-tagline" -> {
                String line = tag != null ? tag : (t.tagline().isEmpty() ? null : t.tagline());
                h.append(t.hasLogo() ? logo(t) : "<div class=\"wm\">" + esc(word) + "</div>");
                if (line != null) h.append("<div class=\"tag\">").append(esc(line)).append("</div>");
            }
            case "badge" -> {
                h.append("<div class=\"badge\">");
                if (k.decoration().embroidery()) {
                    // Inside a stitched ring there is room for one bold element only: words at a
                    // stitchable size would overflow it.
                    h.append(t.hasLogo() ? logo(t) : "<div class=\"wm\">" + esc(word) + "</div>");
                    h.append("</div>");
                    return;
                }
                if (t.hasLogo()) h.append(logo(t));
                h.append("<div class=\"wm\">").append(esc(word)).append("</div>");
                if (tag != null) h.append("<div class=\"tag\" style=\"font-size:max(var(--min),3.6cqmin)\">").append(esc(tag)).append("</div>");
                h.append("</div>");
            }
            default -> h.append(t.hasLogo() ? logo(t) : "<div class=\"wm\">" + esc(word) + "</div>");
        }
    }

    private static void sheet(StringBuilder h, Composition k, String variant) {
        LayoutContent c = k.content();
        BrandTokens t = k.brand();
        if (c.headline() != null) h.append("<div class=\"sh\" style=\"color:var(--head)\">").append(esc(c.headline())).append("</div>");
        List<String> cells = new ArrayList<>();
        if (!c.icons().isEmpty()) {
            for (LayoutContent.Icon i : c.icons()) {
                cells.add("<div class=\"cell\">" + i.svg() + (i.name() == null ? "" : "<span>" + esc(i.name()) + "</span>") + "</div>");
            }
        } else {
            // No drawn elements: lay out the brand's own kit (logo, colours, a motif tile).
            if (t.hasLogo()) cells.add("<div class=\"cell\"><div class=\"logo\" style=\"height:20cqmin\">" + logoInner(t) + "</div><span>Logo</span></div>");
            for (String[] sw : new String[][]{{t.primary(), "Primary"}, {t.secondary(), "Secondary"}, {t.accent(), "Accent"}, {t.neutral(), "Neutral"}}) {
                cells.add("<div class=\"cell\"><div class=\"sw\" style=\"background:" + sw[0] + "\"></div><span>" + sw[1] + " " + sw[0] + "</span></div>");
            }
            String motif = c.motif() == null || "none".equals(c.motif()) ? "dots" : c.motif();
            cells.add("<div class=\"cell\"><div class=\"sw\">" + motifSvg(motif, 40, 40, t.primary(), 0.9, c.motifScale(), "s") + "</div><span>Pattern</span></div>");
        }
        int n = cells.size();
        int cols = "row".equals(variant) ? n : (int) Math.ceil(Math.sqrt(n * Math.max(0.6, k.geometry().trimW() / k.geometry().trimH())));
        h.append("<div class=\"grid\" style=\"--cols:").append(Math.max(1, cols)).append(";--n:").append(Math.max(1, n)).append("\">");
        cells.forEach(h::append);
        h.append("</div>");
    }

    // ---- Pieces --------------------------------------------------------------------------

    private static void textBlock(StringBuilder h, String headline, String subhead, String body) {
        if (headline != null) h.append("<div class=\"hl\">").append(esc(headline)).append("</div>");
        if (subhead != null) h.append("<div class=\"sh\">").append(esc(subhead)).append("</div>");
        if (body != null) h.append("<div class=\"tx\">").append(paragraphs(body)).append("</div>");
    }

    private static void contact(StringBuilder h, LayoutContent.Contact c) {
        if (c == null) return;
        h.append("<div class=\"ct\">");
        contactLines(h, c, false);
        h.append("</div>");
    }

    private static void contactLines(StringBuilder h, LayoutContent.Contact c, boolean compact) {
        if (!compact && c.name() != null) h.append("<div class=\"n\">").append(esc(c.name())).append("</div>");
        if (!compact && c.title() != null) h.append("<div class=\"t\">").append(esc(c.title())).append("</div>");
        if (compact && c.name() != null) h.append("<div><strong>").append(esc(c.name())).append("</strong></div>");
        for (String line : new String[]{c.phone(), c.email(), c.web(), compact ? null : c.address()}) {
            if (line != null) h.append("<div>").append(esc(line)).append("</div>");
        }
    }

    private static void items(StringBuilder h, List<LayoutContent.Item> items) {
        if (items.isEmpty()) return;
        h.append("<ul class=\"items\">");
        for (LayoutContent.Item i : items) {
            h.append("<li><span class=\"l\">").append(esc(i.label()));
            if (i.detail() != null) h.append("<span class=\"d\">").append(esc(i.detail())).append("</span>");
            h.append("</span>");
            if (i.value() != null) h.append("<span class=\"v\">").append(esc(i.value())).append("</span>");
            h.append("</li>");
        }
        h.append("</ul>");
    }

    private static String logoOrWordmark(Composition k, String wordSize) {
        BrandTokens t = k.brand();
        if (t.hasLogo()) return logo(t);
        return "<div class=\"wm\" style=\"font-size:max(var(--min)," + wordSize + ")\">" + esc(t.name()) + "</div>";
    }

    private static String logo(BrandTokens t) {
        return "<div class=\"logo\">" + logoInner(t) + "</div>";
    }

    private static String logoInner(BrandTokens t) {
        if (t.logoSvg() != null) return t.logoSvg();
        return "<img alt=\"\" src=\"" + t.logoDataUri() + "\">";
    }

    private static String paragraphs(String body) {
        StringBuilder p = new StringBuilder();
        for (String para : body.split("\\n\\s*\\n|\\n")) {
            if (!para.isBlank()) p.append("<p>").append(esc(para.trim())).append("</p>");
        }
        return p.toString();
    }

    // ---- Patterns and motifs -----------------------------------------------------------------

    private static String patternLayer(Composition k, String variant) {
        PageGeometry g = k.geometry();
        BrandTokens t = k.brand();
        double w = g.trimW() + 2 * g.bleed();
        double hgt = g.trimH() + 2 * g.bleed();
        String fg = Colours.contrast(t.colour(k.content().background() == null ? "primary" : k.content().background()), t.accent()) > 1.4
            ? t.accent() : t.paper();
        if ("logo-repeat".equals(variant)) {
            String uri = logoUri(t);
            if (uri != null) {
                double cell = Math.max(8, Math.min(g.trimW(), g.trimH()) / 4.0 * k.content().motifScale());
                return "<div class=\"pattern\"><svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " + fmt(w) + " " + fmt(hgt)
                    + "\" preserveAspectRatio=\"none\"><defs><pattern id=\"lr\" width=\"" + fmt(cell) + "\" height=\"" + fmt(cell)
                    + "\" patternUnits=\"userSpaceOnUse\"><image href=\"" + uri + "\" x=\"" + fmt(cell * 0.2) + "\" y=\"" + fmt(cell * 0.2)
                    + "\" width=\"" + fmt(cell * 0.6) + "\" height=\"" + fmt(cell * 0.6) + "\"/></pattern></defs>"
                    + "<rect width=\"100%\" height=\"100%\" fill=\"url(#lr)\"/></svg></div>";
            }
            variant = "dots";
        }
        return "<div class=\"pattern\">" + motifSvg(variant, w, hgt, fg, 0.85, k.content().motifScale(), "p") + "</div>";
    }

    private static String logoUri(BrandTokens t) {
        if (t.logoDataUri() != null) return t.logoDataUri();
        if (t.logoSvg() == null) return null;
        String svg = t.logoSvg().contains("xmlns=") ? t.logoSvg() : t.logoSvg().replaceFirst("<svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"");
        return "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * A repeating motif covering {@code w × h} mm. The period divides the width evenly, so a
     * pattern tile repeats seamlessly side to side.
     */
    static String motifSvg(String motif, double w, double h, String fg, double opacity, double scale, String id) {
        double base = Math.max(3, Math.min(w, h) / 8.0) * scale;
        double p = w / Math.max(1, Math.round(w / base));
        String pid = "mt-" + id;
        String shape = switch (motif) {
            case "stripes" -> "<rect width=\"" + fmt(p / 2) + "\" height=\"" + fmt(p) + "\" fill=\"" + fg + "\"/>";
            case "grid" -> "<path d=\"M0 0H" + fmt(p) + "M0 0V" + fmt(p) + "\" stroke=\"" + fg + "\" stroke-width=\"" + fmt(p * 0.05) + "\" fill=\"none\"/>";
            case "waves" -> "<path d=\"M0 " + fmt(p / 2) + " Q" + fmt(p / 4) + " " + fmt(p * 0.2) + " " + fmt(p / 2) + " " + fmt(p / 2)
                + " T" + fmt(p) + " " + fmt(p / 2) + "\" stroke=\"" + fg + "\" stroke-width=\"" + fmt(p * 0.08) + "\" fill=\"none\"/>";
            case "chevrons" -> "<path d=\"M0 " + fmt(p * 0.7) + " L" + fmt(p / 2) + " " + fmt(p * 0.3) + " L" + fmt(p) + " " + fmt(p * 0.7)
                + "\" stroke=\"" + fg + "\" stroke-width=\"" + fmt(p * 0.1) + "\" fill=\"none\"/>";
            case "circles" -> "<circle cx=\"" + fmt(p / 2) + "\" cy=\"" + fmt(p / 2) + "\" r=\"" + fmt(p * 0.32) + "\" stroke=\"" + fg
                + "\" stroke-width=\"" + fmt(p * 0.06) + "\" fill=\"none\"/>";
            case "corner" -> null;
            default -> "<circle cx=\"" + fmt(p / 2) + "\" cy=\"" + fmt(p / 2) + "\" r=\"" + fmt(p * 0.14) + "\" fill=\"" + fg + "\"/>";
        };
        String open = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 " + fmt(w) + " " + fmt(h) + "\" preserveAspectRatio=\"none\">";
        if (shape == null) {
            double r = Math.min(w, h) * 0.55 * scale;
            return open + "<g fill=\"none\" stroke=\"" + fg + "\" stroke-opacity=\"" + fmt(opacity * 2.5) + "\" stroke-width=\"" + fmt(r * 0.06) + "\">"
                + "<circle cx=\"" + fmt(w) + "\" cy=\"" + fmt(h) + "\" r=\"" + fmt(r) + "\"/><circle cx=\"" + fmt(w) + "\" cy=\"" + fmt(h)
                + "\" r=\"" + fmt(r * 0.72) + "\"/><circle cx=\"" + fmt(w) + "\" cy=\"" + fmt(h) + "\" r=\"" + fmt(r * 0.44) + "\"/></g></svg>";
        }
        return open + "<defs><pattern id=\"" + pid + "\" width=\"" + fmt(p) + "\" height=\"" + fmt(p) + "\" patternUnits=\"userSpaceOnUse\">"
            + shape + "</pattern></defs><rect width=\"100%\" height=\"100%\" fill=\"url(#" + pid + ")\" opacity=\"" + fmt(opacity) + "\"/></svg>";
    }

    // ---- Marks and proof -----------------------------------------------------------------------

    static String cropMarks(PageGeometry g) {
        StringBuilder s = new StringBuilder("<svg class=\"marks\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
            .append(fmt(g.pageW())).append(' ').append(fmt(g.pageH())).append("\"><g stroke=\"#000000\" stroke-width=\"0.1\">");
        for (PageGeometry.Line l : g.cropMarks()) {
            s.append("<line x1=\"").append(fmt(l.x1())).append("\" y1=\"").append(fmt(l.y1())).append("\" x2=\"")
                .append(fmt(l.x2())).append("\" y2=\"").append(fmt(l.y2())).append("\"/>");
        }
        return s.append("</g></svg>").toString();
    }

    private static String proofOverlay(Composition k) {
        PageGeometry g = k.geometry();
        PageGeometry.Rect t = g.trim();
        PageGeometry.Rect sa = g.safeArea();
        double fs = Math.max(2.4, Math.min(g.trimW(), g.trimH()) * 0.16);
        StringBuilder s = new StringBuilder("<svg class=\"proof\" xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
            .append(fmt(g.pageW())).append(' ').append(fmt(g.pageH())).append("\">");
        if (!g.digital()) {
            s.append(rectOutline(t, "#d6007a", "1 0.6"));
        }
        s.append(rectOutline(sa, "#0094c6", "0.8 0.8"));
        s.append("<text x=\"").append(fmt(t.x() + t.w() / 2)).append("\" y=\"").append(fmt(t.y() + t.h() / 2))
            .append("\" text-anchor=\"middle\" dominant-baseline=\"middle\" font-family=\"Arial,sans-serif\" font-weight=\"700\" font-size=\"")
            .append(fmt(fs)).append("\" fill=\"#808080\" fill-opacity=\"0.22\" transform=\"rotate(-28 ")
            .append(fmt(t.x() + t.w() / 2)).append(' ').append(fmt(t.y() + t.h() / 2)).append(")\">PROOF</text>");
        if (g.marks()) {
            PrintSpec spec = k.spec();
            String note = k.label() + " · trim " + fmt(spec.trimW()) + "×" + fmt(spec.trimH()) + " " + spec.unit().name().toLowerCase(Locale.ROOT)
                + " · bleed " + fmt(spec.bleed()) + " · safe " + fmt(spec.safe()) + " · " + spec.colourMode() + " · PROOF";
            s.append("<text x=\"").append(fmt(t.x())).append("\" y=\"").append(fmt(Math.max(1.6, g.margin() - g.bleed() - 1.2)))
                .append("\" font-family=\"Arial,sans-serif\" font-size=\"1.6\" fill=\"#333333\">").append(esc(note)).append("</text>");
        }
        return s.append("</svg>").toString();
    }

    private static String rectOutline(PageGeometry.Rect r, String colour, String dash) {
        return "<rect x=\"" + fmt(r.x()) + "\" y=\"" + fmt(r.y()) + "\" width=\"" + fmt(r.w()) + "\" height=\"" + fmt(r.h())
            + "\" fill=\"none\" stroke=\"" + colour + "\" stroke-width=\"0.15\" stroke-dasharray=\"" + dash + "\"/>";
    }

    // ---- Helpers ---------------------------------------------------------------------------

    static String mm(double v) {
        return fmt(v) + "mm";
    }

    static String fmt(double v) {
        if (Math.abs(v - Math.rint(v)) < 1e-9) return Long.toString(Math.round(v));
        return String.format(Locale.ROOT, "%.3f", v).replaceAll("0+$", "");
    }

    /** HTML-escapes text and attribute values. */
    public static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '&' -> b.append("&amp;");
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                default -> b.append(ch);
            }
        }
        return b.toString();
    }
}
