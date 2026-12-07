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

    /**
     * Everything one composition needs. {@code designed} is content a designer wrote (or one panel
     * of a folded side): a headline it left empty shows none, instead of the brand name, so the
     * name is not repeated beside the logo, on every side, or squeezed onto a spine. Only a product
     * laid out from the brand alone falls back to the name.
     */
    public record Composition(PrintSpec spec, PageGeometry geometry, LayoutFamily family, BrandTokens brand,
                              LayoutContent content, boolean proof, boolean webFonts, String label,
                              Decoration decoration, boolean designed, String kind) {
        public Composition {
            if (decoration == null) decoration = Decoration.PRINT;
        }

        public Composition(PrintSpec spec, PageGeometry geometry, LayoutFamily family, BrandTokens brand,
                           LayoutContent content, boolean proof, boolean webFonts, String label,
                           Decoration decoration, boolean designed) {
            this(spec, geometry, family, brand, content, proof, webFonts, label, decoration, designed, null);
        }

        /** True for a letterhead: the header band and footer only, the middle left blank. */
        boolean letterhead() {
            return family == LayoutFamily.DOCUMENT && LetterheadBand.is(kind);
        }

        public Composition(PrintSpec spec, PageGeometry geometry, LayoutFamily family, BrandTokens brand,
                           LayoutContent content, boolean proof, boolean webFonts, String label, Decoration decoration) {
            this(spec, geometry, family, brand, content, proof, webFonts, label, decoration, false);
        }

        public Composition(PrintSpec spec, PageGeometry geometry, LayoutFamily family, BrandTokens brand,
                           LayoutContent content, boolean proof, boolean webFonts, String label) {
            this(spec, geometry, family, brand, content, proof, webFonts, label, Decoration.PRINT);
        }

        /** The headline to show: the content's, else the brand name, unless the content was designed. */
        String headlineOrName() {
            if (content.headline() != null) {
                // A logo that already carries the name is not followed by the name again in type.
                return content.showLogo() && brand.hasLogo() && sameWords(content.headline(), brand.name())
                    ? null : content.headline();
            }
            return designed ? null : brand.name();
        }
    }

    /** True when two texts are the same words, ignoring case, spacing and punctuation. */
    static boolean sameWords(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
        return !x.isEmpty() && x.equals(b.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", ""));
    }

    /** The colour under the logo: the page, or the panel in the layouts that set the logo on it. */
    public static String logoGround(BrandTokens t, LayoutFamily family, LayoutContent c, String kind) {
        // A letterhead is always on white paper, whatever variant the designer named.
        return family == LayoutFamily.DOCUMENT && LetterheadBand.is(kind) ? "#ffffff" : logoGround(t, family, c);
    }

    public static String logoGround(BrandTokens t, LayoutFamily family, LayoutContent c) {
        String bg = t.colour(c.background() != null ? c.background() : defaultBackground(family));
        String variant = family.variantOr(c.variant());
        boolean onPanel = (family == LayoutFamily.CARD && "split".equals(variant))
            || (family == LayoutFamily.DOCUMENT && ("banded".equals(variant) || "sidebar".equals(variant)));
        if (!onPanel) return bg;
        return t.primary().equals(bg) ? t.secondary() : t.primary();
    }

    /**
     * The colour way of a logo version that reads on its ground: the reversed file on a dark
     * ground, a dark one (full colour, else one colour) on a light ground; otherwise the placed one.
     */
    public static String colourwayOn(java.util.Set<String> files, String placed, String ground) {
        if (files == null || ground == null) return placed;
        double dark = Colours.contrast(LogoTone.DARK_INK, ground), light = Colours.contrast(LogoTone.LIGHT_INK, ground);
        boolean reversed = "reversed".equals(placed);
        if (!reversed && dark < LogoTone.READABLE && light > dark && files.contains("reversed")) return "reversed";
        if (reversed && light < LogoTone.READABLE && dark > light) {
            if (files.contains("full")) return "full";
            if (files.contains("one")) return "one";
        }
        return placed;
    }

    /**
     * True when the design has no background of its own: merch art on a garment, or a wrap left on
     * paper, which prints no ink (the mug's own white, not a cream label with edges). The renderer
     * asks the same question so the picture keeps the transparency.
     */
    public static boolean transparent(PrintSpec spec, LayoutContent c) {
        return spec.transparent()
            || (Cylinder.of(spec) != null && (c.background() == null || "paper".equals(c.background())));
    }

    public static String compose(Composition k) {
        PageGeometry g = k.geometry();
        BrandTokens t = k.brand();
        LayoutContent c = k.content();
        LayoutFamily family = k.family();
        String variant = family.variantOr(c.variant());
        Cylinder wrap = Cylinder.of(k.spec());
        boolean transparent = transparent(k.spec(), c);

        boolean letterhead = k.letterhead();
        String bg = letterhead ? "#ffffff" : t.colour(c.background() != null ? c.background() : defaultBackground(family));
        String ink = Colours.inkOn(bg, t.neutral());
        String headColour = Colours.contrast(bg, t.primary()) >= 3 ? t.primary() : ink;
        String accent = t.colour(c.accent() != null ? c.accent() : "accent");
        if (Colours.contrast(accent, bg) < 1.5) accent = headColour;
        String panel = t.primary().equals(bg) ? t.secondary() : t.primary();
        String panelInk = Colours.inkOn(panel, t.paper());

        StringBuilder h = new StringBuilder(16_000);
        h.append("<!doctype html><html><head><meta charset=\"utf-8\"><title>").append(esc(k.label())).append("</title>");
        if (k.webFonts()) h.append(fontLink(t));
        h.append("<style>").append(scaledLogos(css(k, bg, ink, headColour, accent, panel, panelInk, transparent)))
            .append(".safe{--logo-k:").append(fmt(c.logoScale())).append("}")
            .append(letterhead ? ":root{" + LetterheadBand.vars(t, ink) + "}" + LetterheadBand.css() : "")
            .append(wrapFront(k, wrap)).append(posterMargin(k, family, variant, wrap)).append("</style></head><body>");
        Decoration deco = k.decoration();
        h.append(deco.embroidery() ? "<div class=\"page emb\">" : deco.engraving() ? "<div class=\"page eng\">" : "<div class=\"page\">");
        // A laser marks every covered pixel in one tone, so a logo's light shapes (a letter knocked
        // out of a disc) would vanish into a solid blob. Light fills become see-through instead.
        if (deco.engraving() && LogoTones.mixed(t)) {
            h.append("<svg width=\"0\" height=\"0\" style=\"position:absolute\" aria-hidden=\"true\"><filter id=\"eng-knock\" ")
                .append("color-interpolation-filters=\"sRGB\"><feColorMatrix type=\"matrix\" values=\"1 0 0 0 0  0 1 0 0 0  0 0 1 0 0  ")
                .append("-0.51 -1.716 -0.173 2 0\"/><feComponentTransfer><feFuncA type=\"discrete\" tableValues=\"0 1\"/>")
                .append("</feComponentTransfer></filter></svg><style>.eng .logo svg,.eng .logo img{filter:url(#eng-knock)}</style>");
        }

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
            if (!"none".equals(motif) && !transparent && !letterhead) {
                h.append("<div class=\"motif\">")
                    .append(motifSvg(motif, g.trimW() + 2 * g.bleed(), g.trimH() + 2 * g.bleed(),
                        Colours.contrast(bg, t.secondary()) > 1.2 ? t.secondary() : t.accent(), 0.18, c.motifScale(), "m"))
                    .append("</div>");
            }
            if (!letterhead) h.append(panels(k, family, variant));
        }

        // The safe area is the size container, and a container query cannot restyle the container
        // itself, so its shape is a class instead. "landscape" turns a split poster sideways (the
        // panel behind it, from panels(), uses the same test); "wide" is a strip such as a cap front,
        // where a logo and a line sit side by side.
        double aspect = wrap == null ? safeAspect(g) : frontAspect(g, wrap);
        h.append("<div class=\"trim\"><div class=\"safe ").append(family.name().toLowerCase(Locale.ROOT))
            .append(aspect > LANDSCAPE ? " landscape" : "")
            .append(aspect > WIDE ? " wide" : "")
            .append(aspect > 0 && aspect < TALL ? " tall" : "")
            .append(" v-").append(variant).append("\">");
        switch (family) {
            case CARD -> card(h, k, variant);
            case DOCUMENT -> {
                if (letterhead) LetterheadBand.page(h, t, c.contact());
                else document(h, k, variant);
            }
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

    /**
     * On a wrap round a mug or bottle only about a third of the circumference faces whoever looks at
     * it, centred opposite the handle where the wrap is centred, so the content keeps to that front.
     */
    static String wrapFront(Composition k, Cylinder wrap) {
        if (wrap == null || !(wrap.wrapWidth() > 0)) return "";
        PageGeometry g = k.geometry();
        double side = (g.trimW() - frontMm(g, wrap)) / 2;
        return side > g.safe() ? ".safe{left:" + mm(side) + ";right:" + mm(side) + "}" : "";
    }

    /**
     * A print's safe inset is a few millimetres whatever its size, which on a poster or a banner
     * puts the words against the edge. A poster keeps a margin of about 6% of its short side; a
     * split poster's halves carry their own padding.
     */
    static String posterMargin(Composition k, LayoutFamily family, String variant, Cylinder wrap) {
        if (family != LayoutFamily.POSTER || wrap != null || "split".equals(variant)) return "";
        PageGeometry g = k.geometry();
        double pad = 0.06 * Math.min(g.trimW(), g.trimH()) - g.safe();
        return pad > 1 ? ".safe{padding:" + mm(pad) + "}" : "";
    }

    /** The width of a wrap's front, in mm: a third of the circumference, inside the safe area. */
    static double frontMm(PageGeometry g, Cylinder wrap) {
        return Math.min(g.trimW() - 2 * g.safe(), g.trimW() * (wrap.circumference() / 3) / wrap.wrapWidth());
    }

    static double frontAspect(PageGeometry g, Cylinder wrap) {
        double sh = g.trimH() - 2 * g.safe();
        return sh > 0 ? frontMm(g, wrap) / sh : 0;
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
        // The band grows with the header (a tall logo, a long address) and runs out to the bleed,
        // so the headline below never sits on its edge.
        String out = mm(g.safe() + g.bleed());
        s.append(".document.v-banded{z-index:0}.document.v-banded header{position:relative;padding-bottom:3cqmin}")
            .append(".document.v-banded header::before{content:\"\";position:absolute;z-index:-1;background:var(--panel);left:-").append(out)
            .append(";right:-").append(out).append(";top:-").append(out).append(";bottom:0}");
        s.append(".document.v-sidebar{padding-left:30%}.document.v-sidebar header{position:absolute;left:0;top:0;width:24%;flex-direction:column;color:var(--panel-ink)}");
        s.append(".document.v-sidebar header .ct{text-align:left}.document.v-sidebar header .wm{color:var(--panel-ink);white-space:normal}");
        s.append(".document.v-sidebar .hl{margin-top:0}");
        // Poster
        s.append(".poster{gap:3.2cqmin}.poster .logo{height:13cqmin}.poster .hl{font-size:max(var(--min),calc(12cqmin * var(--hl-k,1)))}");
        s.append(".poster.v-centered{align-items:center;justify-content:center;text-align:center}.poster.v-centered .cta{align-self:center}");
        s.append(".poster.v-centered .logo{justify-content:center}");
        s.append(".poster footer{margin-top:auto}.poster.v-centered footer{margin-top:3cqmin}");
        // Tall (a pull-up banner): read from metres away, top to bottom, so the logo and message are
        // big, the message sits in the middle of the height and the address at the foot.
        s.append(".poster.tall{gap:5cqmin}.poster.tall .logo{height:24cqmin}.poster.tall .hl{font-size:max(var(--min),calc(16cqmin * var(--hl-k,1)))}");
        s.append(".poster.tall .sh{font-size:max(var(--min),7cqmin)}.poster.tall .tx{font-size:max(var(--min),5cqmin)}");
        s.append(".poster.tall .cta{font-size:max(var(--min),6.5cqmin)}.poster.tall footer{font-size:max(var(--min),5.5cqmin)}");
        s.append(".poster.v-split{gap:0}.poster.v-split .a,.poster.v-split .b{display:flex;flex-direction:column;gap:3cqmin;padding:3cqmin}");
        s.append(".poster.v-split .a{flex:0 0 45%;justify-content:center;color:var(--panel-ink)}.poster.v-split .a .hl{color:var(--panel-ink)}");
        s.append(".poster.v-split .b{flex:1 1 auto;justify-content:center}");
        s.append(splitCrossing(g));
        s.append(".poster.landscape.v-split{flex-direction:row}.poster.landscape .hl{font-size:max(var(--min),calc(11cqmin * var(--hl-k,1)))}");
        // Mark
        s.append(".mark{align-items:center;justify-content:center;text-align:center;gap:4cqmin}");
        s.append(".mark.v-logo .logo{height:88cqmin;justify-content:center}.mark.v-logo-and-wordmark .logo{height:56cqmin;justify-content:center}");
        s.append(".mark .wm{font-size:var(--wm-size)}.mark .tag{font-size:max(var(--min),5cqmin);letter-spacing:.18em;text-transform:uppercase;color:var(--head)}");
        s.append(".badge{width:92cqmin;height:92cqmin;border-radius:50%;border:2.4cqmin solid var(--head);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:2cqmin;padding:10cqmin}");
        s.append(".badge .logo{height:30cqmin}.badge .wm{font-size:var(--badge-size);white-space:normal}");
        // Logo and tagline, no name: stacked, or side by side on a wide strip (a cap front).
        s.append(".mark.v-logo-and-tagline .logo{height:58cqmin;justify-content:center}.mark.v-logo-and-tagline .tag{max-width:100%}");
        s.append(".mark.wide.v-logo-and-tagline{flex-direction:row;gap:6cqmin}");
        s.append(".mark.wide.v-logo-and-tagline .logo{height:86cqmin;flex:0 1 auto;min-width:0}.mark.wide.v-logo-and-tagline .tag{text-align:left;max-width:max(58%,calc(100% - 92cqmin))}");
        // Stitched: thread cannot hold hairlines or tight tracking.
        s.append(".emb .badge{border-width:max(1.6mm,2.4cqmin)}.emb .badge .logo{height:56cqmin}.emb .mark .tag{letter-spacing:.04em;line-height:1.1}.emb .mark.v-logo .logo{height:100cqmin}");
        // Stitches hold only heavy strokes: thin text drops out of the satin columns.
        s.append(".emb .mark .tag,.emb .mark .wm,.emb .hl,.emb .sh{font-weight:900}");
        // Only the brand's regular weights are loaded, and a serif's hairlines are far under a
        // millimetre: an outline in the text's own colour thickens every stroke, open tracking
        // keeps the letters apart.
        s.append(".emb .mark .wm,.emb .hl{-webkit-text-stroke:.08em currentColor;letter-spacing:.04em}");
        s.append(".emb .mark .tag,.emb .sh{-webkit-text-stroke:.05em currentColor}");
        // Engraved: a laser cuts one tone and fine strokes burn away, so small lines go bold.
        s.append(".eng .mark .tag{font-weight:700;letter-spacing:.1em;-webkit-text-stroke:.03em currentColor}.eng .mark .wm{font-weight:700;-webkit-text-stroke:.03em currentColor}");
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

    static String fontLink(BrandTokens t) {
        List<String> fams = new ArrayList<>();
        fams.add(t.headingFont());
        if (!t.bodyFont().equals(t.headingFont())) fams.add(t.bodyFont());
        StringBuilder u = new StringBuilder("https://fonts.googleapis.com/css2?");
        for (int i = 0; i < fams.size(); i++) {
            if (i > 0) u.append('&');
            u.append("family=").append(fams.get(i).replace(' ', '+')).append(":wght@400;600;700");
        }
        u.append("&display=block");
        StringBuilder links = new StringBuilder("<link rel=\"stylesheet\" href=\"" + esc(u.toString()) + "\">");
        // Google answers 400 to the whole weighted request when one family lacks a weight; a plain
        // request per family still loads it.
        for (String f : fams) {
            links.append("<link rel=\"stylesheet\" href=\"")
                .append(esc("https://fonts.googleapis.com/css2?family=" + f.replace(' ', '+') + "&display=block")).append("\">");
        }
        return links.toString();
    }

    // ---- Bleed panels ------------------------------------------------------------------------

    /** Safe-area width over height above which a layout is landscape (a split poster turns sideways). */
    static final double LANDSCAPE = 1.15;
    /** Safe-area width over height above which a layout is a wide strip (a cap front, a pen barrel). */
    static final double WIDE = 1.8;
    /** Safe-area width over height below which a layout is tall (a pull-up banner, a door sign). */
    static final double TALL = 0.6;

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
                case "edge" -> panel(0, 0, g.bleed() + edgeBar(g), g.trimH() + 2 * g.bleed(), "var(--accent)");
                default -> "";
            };
            case DOCUMENT -> switch (variant) {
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

    /**
     * On an upright split poster a long headline may run on past the panel's edge, which is a
     * look worth keeping, as long as it reads: the panel's half grows with the headline, and the
     * headline's letters take the panel ink above the edge and the page's headline colour below
     * it. The colours are a gradient fixed to the page with a hard stop at the edge, which the
     * text clips, so a letter crossing the edge changes colour exactly there.
     */
    static String splitCrossing(PageGeometry g) {
        double edge = g.margin() + g.safe() + 0.45 * (g.trimH() - 2 * g.safe());
        return ".poster.v-split:not(.landscape) .a{flex:0 0 auto;min-height:45%}"
            + ".poster.v-split:not(.landscape) .a .hl{background:linear-gradient(to bottom,var(--panel-ink) "
            + mm(edge) + ",var(--head) " + mm(edge) + ") fixed;-webkit-background-clip:text;background-clip:text;"
            + "-webkit-text-fill-color:transparent;color:transparent}";
    }

    /** Width of an edge card's accent bar, from the trim's left edge, in mm. */
    private static double edgeBar(PageGeometry g) {
        return Math.max(g.safe() * 0.7, 0.06 * g.trimW());
    }

    /**
     * How far an edge card's content moves in from the safe area's left so it clears the bar,
     * with a gap like the one between the bar and the trim's other edges.
     */
    private static double edgeIndent(PageGeometry g) {
        return Math.max(0, edgeBar(g) + Math.max(0.5 * g.safe(), 0.025 * g.trimW()) - g.safe());
    }

    private static String panel(double x, double y, double w, double h, String fill) {
        return "<div class=\"panelfill\" style=\"left:" + mm(x) + ";top:" + mm(y) + ";width:" + mm(w) + ";height:" + mm(h)
            + ";background:" + fill + "\"></div>";
    }

    // ---- Families --------------------------------------------------------------------------

    private static void card(StringBuilder h, Composition k, String variant) {
        LayoutContent c = k.content();
        BrandTokens t = k.brand();
        String name = k.headlineOrName();
        switch (variant) {
            case "split" -> {
                h.append("<div class=\"side\">").append(logoOrWordmark(k, "7cqmin")).append("</div>");
                h.append("<div class=\"main\">");
                textBlock(h, name, c.subhead(), c.body());
                contact(h, c.contact());
                h.append("</div>");
            }
            case "edge" -> {
                h.append("<div class=\"main\" style=\"padding-left:").append(mm(edgeIndent(k.geometry()))).append("\">");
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
        String headline = k.headlineOrName();
        // An upright split poster lets a long headline run on past its panel (see splitCrossing),
        // so it is set big; elsewhere a long headline is set smaller to keep to its space.
        boolean crossing = "split".equals(variant) && safeAspect(k.geometry()) <= LANDSCAPE;
        double hk = crossing ? crossingScale(headline, k.geometry(), c) : headlineScale(headline);
        String hl = headline == null ? "" : "<div class=\"hl\"" + (hk < 1 ? " style=\"--hl-k:" + fmt(hk) + "\"" : "")
            + ">" + esc(headline) + "</div>";
        switch (variant) {
            case "split" -> {
                // The logo's colour way was chosen for the page's background, so it sits on the
                // background half, never on the panel.
                h.append("<div class=\"a\">").append(hl).append("</div><div class=\"b\">");
                if (c.showLogo()) h.append(logoOrWordmark(k, "9cqmin"));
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
                if (headline != null) h.append("<div class=\"rule\"></div>").append(hl);
                if (c.subhead() != null) h.append("<div class=\"sh\">").append(esc(c.subhead())).append("</div>");
                if (c.body() != null) h.append("<div class=\"tx\">").append(paragraphs(c.body())).append("</div>");
                if (c.cta() != null) h.append("<div class=\"cta\">").append(esc(c.cta())).append("</div>");
                footer(h, c);
            }
            default -> {
                boolean tall = safeAspect(k.geometry()) < TALL;
                if (c.showLogo()) h.append(logoOrWordmark(k, "9cqmin"));
                if (tall) h.append("<div class=\"grow\"></div>");
                h.append(hl);
                if (c.subhead() != null) h.append("<div class=\"sh\">").append(esc(c.subhead())).append("</div>");
                if (c.body() != null) h.append("<div class=\"tx\">").append(paragraphs(c.body())).append("</div>");
                items(h, c.items());
                if (c.cta() != null) h.append("<div class=\"cta\">").append(esc(c.cta())).append("</div>");
                if (tall) h.append("<div class=\"grow\"></div>");
                footer(h, c);
            }
        }
    }

    /**
     * A poster headline is sized for a short line; a long one (a purpose statement) is set smaller
     * so it keeps to its space: the size falls with the square root of its length past 24
     * characters, down to half.
     */
    static double headlineScale(String headline) {
        return headlineScale(headline, 24);
    }

    /**
     * The biggest size, up to the full 12cqmin, at which an upright split poster's headline and
     * the lower half's content still fit the page, by a rough measure: a bold glyph is about half
     * an em wide, lines are 1.15 em, and each block below takes a set share of the width.
     */
    static double crossingScale(String headline, PageGeometry g, LayoutContent c) {
        if (headline == null) return 1;
        double sw = g.trimW() - 2 * g.safe(), sh = g.trimH() - 2 * g.safe();
        if (sw <= 0 || sh <= 0) return 1;
        double below = 6 + 3 + (c.showLogo() ? 16 : 0) + (c.subhead() != null ? 9 : 0) + (c.body() != null ? 16 : 0)
            + (c.cta() != null ? 10 : 0) + (c.contact() != null ? 9 : 0) + (c.items() == null ? 0 : 7 * c.items().size());
        double room = 100 * sh / sw - 6 - below;
        for (double k = 1; k > 0.5; k = Math.round((k - 0.05) * 100) / 100.0) {
            double fs = 12 * k;
            int perLine = Math.max(1, (int) (94 / (0.52 * fs)));
            int lines = (int) Math.ceil(headline.length() * 1.1 / perLine);
            if (lines * fs * 1.15 <= room) return k;
        }
        return 0.5;
    }

    static double headlineScale(String headline, int fits) {
        if (headline == null || headline.length() <= fits) return 1;
        return Math.max(0.5, Math.round(Math.sqrt((double) fits / headline.length()) * 100) / 100.0);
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
        // Size the wordmark to its length so it fills the width without touching the edges.
        double wmPct = Math.min(30, 150.0 / Math.max(4, word.length()));
        double badgePct = Math.min(12, 90.0 / Math.max(4, word.length()));
        h.append("<style>.mark{--wm-size:max(var(--min),").append(fmt(wmPct)).append("cqmin)}.badge{--badge-size:max(var(--min),")
            .append(fmt(badgePct)).append("cqmin)}</style>");

        // Type never goes below the method's floor, so on a small area (a pen barrel, a stitched
        // beanie) words may not fit at all. Measure first: drop the tagline, then the name, and
        // let the logo carry the mark, rather than print words cut off at the edge.
        PageGeometry g = k.geometry();
        Cylinder wrap = Cylinder.of(k.spec());
        double sw = wrap == null ? g.trimW() - 2 * g.safe() : frontMm(g, wrap), sh = g.trimH() - 2 * g.safe();
        double q = Math.min(sw, sh) / 100; // mm per cqmin
        Fit fit = new Fit(Math.max(MIN_TEXT_MM, k.decoration().minTextMm()), k.decoration().embroidery());
        // A logo carrying the mark on its own fills a stitch field to the edge (its inset is the
        // partner's own, PageGeometry.stitched); a print keeps a little air around it.
        String alone = k.decoration().embroidery() ? "100cqmin" : "88cqmin";
        boolean hasLogo = t.hasLogo();
        double wmMm = fit.size(wmPct * q);
        double tagMm = fit.size(5 * q);
        switch (variant) {
            case "wordmark", "logo-and-wordmark" -> {
                boolean withLogo = "logo-and-wordmark".equals(variant) && hasLogo;
                double room = sh - (withLogo ? 60 * q : 0);
                int wmLines = fit.wordLines(word, wmMm, sw);
                boolean showWord = wmLines <= 3 && fit.wordHeight(wmLines, wmMm) <= room;
                if (!showWord && !hasLogo) showWord = true; // nothing else to show
                if (showWord) {
                    if (withLogo) h.append(logo(t));
                    h.append(wordmark(word, wmLines));
                    room -= fit.wordHeight(wmLines, wmMm) + 4 * q;
                } else {
                    h.append(logo(t, alone));
                    room = 0;
                }
                if (tag != null && fit.tagFits(tag, tagMm, sw, room)) h.append("<div class=\"tag\">").append(esc(tag)).append("</div>");
            }
            case "logo-and-tagline" -> {
                String line = tag != null ? tag : (t.tagline().isEmpty() ? null : t.tagline());
                boolean wide = sh > 0 && sw / sh > 1.8;
                boolean showLine;
                if (!hasLogo) {
                    int wmLines = fit.wordLines(word, wmMm, sw);
                    h.append(wordmark(word, wmLines));
                    showLine = line != null && fit.tagFits(line, tagMm, sw, sh - fit.wordHeight(wmLines, wmMm) - 4 * q);
                } else if (wide) {
                    // Side by side: the line has what the logo leaves of the width, full height.
                    showLine = line != null && fit.tagFits(line, tagMm, Math.max(0.58 * sw, sw - 92 * q), sh);
                    h.append(showLine ? logo(t) : logo(t, alone));
                } else {
                    showLine = line != null && fit.tagFits(line, tagMm, sw, sh - 62 * q);
                    h.append(showLine ? logo(t) : logo(t, alone));
                }
                if (showLine) h.append("<div class=\"tag\">").append(esc(line)).append("</div>");
            }
            case "badge" -> {
                h.append("<div class=\"badge\">");
                // Inside the ring: about 60% of its diameter is usable across, 67% down.
                double inW = 60 * q, inH = 67 * q;
                double bMm = fit.size(badgePct * q), bTagMm = fit.size(3.6 * q);
                int wmLines = fit.wordLines(word, bMm, inW);
                double room = inH - (hasLogo ? 32 * q : 0);
                boolean showWord = !k.decoration().embroidery() && wmLines <= 2 && fit.wordHeight(wmLines, bMm) <= room;
                if (!showWord) {
                    // One bold element only: words at a size the method can make would overflow the ring.
                    h.append(hasLogo ? logo(t, "56cqmin") : "<div class=\"wm\">" + esc(word) + "</div>");
                    h.append("</div>");
                    return;
                }
                if (hasLogo) h.append(logo(t));
                // A designed badge with a logo and no headline: the logo is the name, never twice.
                if (!(hasLogo && k.designed() && c.headline() == null)) {
                    h.append("<div class=\"wm\">").append(esc(word)).append("</div>");
                    room -= fit.wordHeight(wmLines, bMm) + 2 * q;
                }
                if (tag != null && fit.tagFits(tag, bTagMm, inW, room)) {
                    h.append("<div class=\"tag\" style=\"font-size:max(var(--min),3.6cqmin)\">").append(esc(tag)).append("</div>");
                }
                h.append("</div>");
            }
            default -> h.append(hasLogo ? logo(t) : "<div class=\"wm\">" + esc(word) + "</div>");
        }
    }

    /** A mark's wordmark, allowed to wrap when it needs more than one line. */
    private static String wordmark(String word, int lines) {
        return "<div class=\"wm\"" + (lines > 1 ? " style=\"white-space:normal;text-wrap:balance\"" : "") + ">" + esc(word) + "</div>";
    }

    /**
     * A rough measure of whether a mark's words fit, in mm: average glyph widths of a bold
     * display face and of tracked capitals, with what stitching adds (outline, open tracking).
     * Erring wide is fine; the cost of a miss is a smaller mark, not clipped words.
     */
    record Fit(double floorMm, boolean stitched) {
        /** Rendered size of a type size given in mm, never under the floor. */
        double size(double mm) {
            return Math.max(floorMm, mm);
        }

        int wordLines(String text, double size, double width) {
            return lines(text, size * (stitched ? 0.66 : 0.58), width);
        }

        double wordHeight(double lines, double size) {
            return lines * size * 1.05;
        }

        /** A tagline fits in at most three lines that also fit the height left. */
        boolean tagFits(String text, double size, double width, double height) {
            int n = lines(text, size * (stitched ? 0.8 : 0.86), width);
            return n <= 3 && n * size * (stitched ? 1.15 : 1.3) <= height;
        }

        /** Lines a greedy word wrap needs; 99 when one word alone is wider than the line. */
        static int lines(String text, double charMm, double width) {
            int max = (int) Math.floor(width / charMm);
            if (max < 1) return 99;
            int n = 1, used = 0;
            for (String w : text.trim().split("\\s+")) {
                if (w.length() > max) return 99;
                if (used == 0) used = w.length();
                else if (used + 1 + w.length() <= max) used += 1 + w.length();
                else { n++; used = w.length(); }
            }
            return n;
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

    private static final java.util.regex.Pattern LOGO_HEIGHT =
        java.util.regex.Pattern.compile("(\\.logo\\{height:)([0-9.]+cqmin)");

    /** Every layout's logo height times the designer's logoScale, never past the safe area. */
    static String scaledLogos(String css) {
        return LOGO_HEIGHT.matcher(css).replaceAll(r -> java.util.regex.Matcher.quoteReplacement(r.group(1) + scaledLogo(r.group(2))));
    }

    static String scaledLogo(String height) {
        return height.endsWith("cqmin") ? "min(100cqmin,calc(" + height + " * var(--logo-k,1)))" : height;
    }

    /** The logo alone at a set height, when it carries a mark on its own. */
    private static String logo(BrandTokens t, String height) {
        return "<div class=\"logo\" style=\"height:" + scaledLogo(height) + ";justify-content:center\">" + logoInner(t) + "</div>";
    }

    static String logoInner(BrandTokens t) {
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

    static String logoUri(BrandTokens t) {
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
