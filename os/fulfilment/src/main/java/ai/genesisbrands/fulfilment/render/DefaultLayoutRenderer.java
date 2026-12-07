package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.LayoutRenderer;
import ai.genesisbrands.fulfilment.PrintTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The layout engine: {@link LayoutComposer} builds the page, the app's {@link HtmlPageRasterizer}
 * prints it, and {@link PrintPdfFinisher} sets the print boxes.
 * <p>
 * Outputs: HTML (always), a print PDF (trim, bleed, crop marks when the spec asks or for a proof),
 * a PNG preview of the trim (the whole page with marks for a proof), and, when the spec's print
 * file is a raster ({@code printFile: png}), a print PNG of the bleed box at the spec's dpi. An
 * app with no rasterizer (genesis-os, which ships no browser) renders HTML only and reports PDF
 * and PNG as unavailable.
 */
@Service
public class DefaultLayoutRenderer implements LayoutRenderer {

    /** Longest side of a preview image, in device pixels. */
    static final int PREVIEW_PX = 1600;
    /** Cap on a raster print file's longest side, in device pixels. */
    static final int MAX_PRINT_PX = 7200;

    private final ObjectProvider<HtmlPageRasterizer> rasterizer;
    private final AssetKindCatalog kinds;
    private final ObjectMapper mapper;
    private final boolean webFonts;

    public DefaultLayoutRenderer(ObjectProvider<HtmlPageRasterizer> rasterizer, AssetKindCatalog kinds, ObjectMapper mapper,
                                 @Value("${genesis.fulfilment.render.web-fonts:true}") boolean webFonts) {
        this.rasterizer = rasterizer;
        this.kinds = kinds;
        this.mapper = mapper;
        this.webFonts = webFonts;
    }

    /**
     * Every output of one layout. {@code pdf}, {@code previewPng} and {@code printPng} may be null.
     * The PDF has one page per side; {@code previewPng} and {@code printPng} are the first side's,
     * and {@code faces} holds each side's preview (and raster print file) in page order.
     */
    public record RenderSet(String html, byte[] pdf, byte[] previewPng, byte[] printPng, PrintSpec spec, LayoutFamily family,
                            List<FaceRender> faces) {}

    /** One printed side: its key and label from the spec, its preview and, for a raster product, its print file. */
    public record FaceRender(String key, String label, byte[] previewPng, byte[] printPng) {}

    /** True when this app can produce PDF and PNG, not only HTML. */
    public boolean canRasterize() {
        return rasterizer.getIfAvailable() != null;
    }

    @Override
    public Rendered render(RenderRequest req) {
        // The client's decoration (embroidered or printed) sets the limits and the look.
        Prepared p = prepare(Decorations.effective(req.template(), req.options()), req.brandTokens(), req.content(), req.proof());
        return switch (req.format()) {
            case HTML -> new Rendered("text/html", p.html.getBytes(StandardCharsets.UTF_8));
            case PDF -> new Rendered("application/pdf", pdf(p));
            case PNG -> new Rendered("image/png", preview(p));
        };
    }

    /**
     * All outputs at once. A spec with one flat side renders one composition; a spec with several
     * sides ({@link PrintSpec#faces()}) renders each from its own content ({@link FaceContent}),
     * and a folded side whose content names panels renders each panel on its own and joins them.
     */
    public RenderSet renderAll(PrintTemplate template, Map<String, Object> brandTokens, Map<String, Object> content, boolean proof) {
        Prepared base = prepare(template, brandTokens, content, proof);
        List<PrintSpec.Face> faces = base.spec.faces();
        PrintSpec.Face first = faces.get(0);
        boolean flat = faces.size() == 1 && !(first.folded() && !FaceContent.panels(content).isEmpty());
        if (!canRasterize()) return new RenderSet(base.html, null, null, null, base.spec, base.family, List.of());
        boolean raster = base.spec.rasterPrintFile() && !proof;
        if (flat) {
            byte[] preview = preview(base);
            byte[] printPng = raster ? printPng(base) : null;
            return new RenderSet(base.html, pdf(base), preview, printPng, base.spec, base.family,
                List.of(new FaceRender(first.key(), first.label(), preview, printPng)));
        }

        List<byte[]> pages = new ArrayList<>();
        List<FaceRender> out = new ArrayList<>();
        String firstHtml = null;
        for (PrintSpec.Face face : faces) {
            Map<String, Object> fc = FaceContent.face(content, faces, face.key());
            if (fc == null) fc = FaceContent.brandSide();
            Map<String, Map<String, Object>> panelContent = FaceContent.panels(fc);
            if (face.folded() && !panelContent.isEmpty()) {
                List<Prepared> parts = new ArrayList<>();
                List<Double> offsets = new ArrayList<>();
                for (PrintSpec.Panel panel : face.panels()) {
                    Map<String, Object> pc = FaceContent.panel(fc, panel.key());
                    parts.add(prepare(panelSpec(base.spec, panel), base, pc, proof, true));
                    offsets.add(base.spec.unit().toMm(panel.x()));
                }
                if (firstHtml == null) firstHtml = parts.get(0).html;
                List<byte[]> pdfs = new ArrayList<>();
                for (Prepared part : parts) pdfs.add(pdf(part));
                List<PageGeometry> geoms = parts.stream().map(x -> x.geometry).toList();
                pages.add(PrintPdfFinisher.stitch(pdfs, geoms, offsets, base.geometry, base.spec, base.label));
                double scale = base.geometry.previewScale(base.geometry.trim(), PREVIEW_PX);
                List<byte[]> previews = new ArrayList<>();
                for (Prepared part : parts) {
                    previews.add(raster().png(part.html, part.geometry.viewportW(), part.geometry.viewportH(), scale,
                        clip(part.geometry.trim()), part.transparent));
                }
                byte[] printPng = null;
                if (raster) {
                    double ps = printScaleFor(base);
                    List<byte[]> prints = new ArrayList<>();
                    for (int i = 0; i < parts.size(); i++) {
                        PageGeometry g = parts.get(i).geometry;
                        PageGeometry.Rect t = g.trim(), b = g.bleedBox();
                        double left = i == 0 ? b.x() : t.x();
                        double right = i == parts.size() - 1 ? b.right() : t.right();
                        prints.add(raster().png(parts.get(i).html, g.viewportW(), g.viewportH(), ps,
                            clip(new PageGeometry.Rect(left, b.y(), right - left, b.h())), parts.get(i).transparent));
                    }
                    printPng = ImageStrip.join(prints);
                }
                out.add(new FaceRender(face.key(), face.label(), ImageStrip.join(previews), printPng));
            } else {
                Prepared p = prepare(base.spec, base, fc, proof, false);
                if (firstHtml == null) firstHtml = p.html;
                pages.add(pdf(p));
                out.add(new FaceRender(face.key(), face.label(), preview(p), raster ? printPng(p) : null));
            }
        }
        byte[] pdf = PrintPdfFinisher.merge(pages, base.geometry, base.spec, base.label);
        return new RenderSet(firstHtml, pdf, out.get(0).previewPng(), out.get(0).printPng(), base.spec, base.family, List.copyOf(out));
    }

    /** A panel as a spec of its own: the panel's width, the side's height, no print areas. */
    static PrintSpec panelSpec(PrintSpec s, PrintSpec.Panel panel) {
        double safe = Math.min(s.safe(), Math.min(panel.w(), s.trimH()) * 0.45);
        return new PrintSpec(panel.w(), s.trimH(), s.unit(), s.bleed(), safe, s.dpi(), s.colourMode(), s.cropMarks(),
            s.layout(), s.printFile(), s.transparent(), s.shape(), List.of());
    }

    private record Prepared(String html, PrintSpec spec, PageGeometry geometry, LayoutFamily family, String label, BrandTokens brand,
                            Decoration decoration, boolean proof, boolean transparent, String kind) {}

    private Prepared prepare(PrintTemplate template, Map<String, Object> brandTokens, Map<String, Object> content, boolean proof) {
        if (template == null) throw new IllegalArgumentException("A template is required");
        PrintSpec spec = PrintSpec.parse(template.getPrintSpecJson(), mapper);
        Decoration decoration = Decoration.of(template.getPrintSpecJson());
        PageGeometry g = geometry(spec, decoration, template.getPrintSpecJson(), proof, mapper);
        LayoutFamily family = LayoutFamily.parse(spec.layout());
        if (family == null) {
            family = kinds.familyFor(template.getAssetKind(), template.getProducedBy());
        }
        String label = template.getName() != null ? template.getName() : String.valueOf(template.getAssetKind());
        BrandTokens brand = BrandTokens.fromMap(brandTokens);
        content = forKind(template.getAssetKind(), content);
        LayoutContent lc = LayoutContent.from(content);
        String html = LayoutComposer.compose(new LayoutComposer.Composition(spec, g, family, brand,
            lc, proof, webFonts, label, decoration, LayoutContent.designed(content), template.getAssetKind()));
        return new Prepared(html, spec, g, family, label, brand, decoration, proof, LayoutComposer.transparent(spec, lc), template.getAssetKind());
    }

    /**
     * Per-kind layout rules applied over what the agent chose. An email signature sits in a mail
     * client, often on white: a quiet card on the paper colour (no side panel or accent bar, no
     * pattern), with the brand's primary as its only accent. The generator applies the same rules
     * before it picks the logo's colour way, so the logo is chosen for the ground it is drawn on.
     */
    public static Map<String, Object> forKind(String kind, Map<String, Object> content) {
        if (kind == null || content == null
            || !"email-signature".equals(kind.toLowerCase(java.util.Locale.ROOT).replace('_', '-'))) return content;
        Map<String, Object> m = new java.util.LinkedHashMap<>(content);
        m.put("variant", "minimal");
        m.put("background", "paper");
        m.put("accent", "primary");
        m.put("motif", "none");
        return m;
    }

    /** Another side or panel of the same template: its own spec and content, the base's family, label and brand. */
    private Prepared prepare(PrintSpec spec, Prepared base, Map<String, Object> content, boolean proof, boolean panel) {
        PageGeometry g = base.decoration.embroidery() && base.geometry.safe() < base.spec.safeMm()
            ? PageGeometry.of(spec, proof).stitched() : PageGeometry.of(spec, proof);
        LayoutContent lc = LayoutContent.from(content);
        String html = LayoutComposer.compose(new LayoutComposer.Composition(spec, g, base.family, base.brand,
            lc, proof, webFonts, base.label, base.decoration, panel || LayoutContent.designed(content), base.kind));
        return new Prepared(html, spec, g, base.family, base.label, base.brand, base.decoration, proof,
            LayoutComposer.transparent(spec, lc), base.kind);
    }

    /**
     * The page for a spec. A stitched design runs to the embroidery area's edge
     * ({@link PageGeometry#stitched}), unless the spec sets its own inset.
     */
    static PageGeometry geometry(PrintSpec spec, Decoration decoration, String specJson, boolean proof, ObjectMapper mapper) {
        PageGeometry g = PageGeometry.of(spec, proof);
        if (!decoration.embroidery()) return g;
        try {
            if (specJson != null && mapper.readTree(specJson).has("safe")) return g;
        } catch (Exception ignored) {
            // an unreadable spec already failed in PrintSpec.parse
        }
        return g.stitched();
    }

    private HtmlPageRasterizer raster() {
        HtmlPageRasterizer r = rasterizer.getIfAvailable();
        if (r == null) {
            throw new IllegalStateException("PDF and PNG rendering need a headless browser (Playwright), which this app does not include; HTML is available");
        }
        return r;
    }

    private byte[] pdf(Prepared p) {
        byte[] raw = raster().pdf(p.html, p.geometry.pageW(), p.geometry.pageH());
        return PrintPdfFinisher.finish(raw, p.geometry, p.spec, p.label);
    }

    /**
     * The picture of the design: the trim, as the finished product looks. Only a proof shows the
     * whole page with its crop marks; a print spec's own marks belong to the print PDF alone.
     */
    private byte[] preview(Prepared p) {
        PageGeometry g = p.geometry;
        PageGeometry.Rect region = previewRegion(g, p.proof);
        double scale = g.previewScale(region, PREVIEW_PX);
        return raster().png(p.html, g.viewportW(), g.viewportH(), scale, clip(region), p.transparent);
    }

    static PageGeometry.Rect previewRegion(PageGeometry g, boolean proof) {
        return proof && g.marks() ? g.page() : g.trim();
    }

    private byte[] printPng(Prepared p) {
        PageGeometry g = p.geometry;
        return raster().png(p.html, g.viewportW(), g.viewportH(), printScaleFor(p), clip(g.bleedBox()), p.transparent);
    }

    /** The spec's dpi over the whole bleed box, capped at {@value #MAX_PRINT_PX} px on the longest side. */
    private static double printScaleFor(Prepared p) {
        PageGeometry g = p.geometry;
        PageGeometry.Rect region = g.bleedBox();
        double scale = g.printScale(p.spec.dpi());
        double longest = Math.max(PageGeometry.cssPx(region.w()), PageGeometry.cssPx(region.h())) * scale;
        if (longest > MAX_PRINT_PX) scale *= MAX_PRINT_PX / longest;
        return scale;
    }

    private static double[] clip(PageGeometry.Rect r) {
        return new double[]{PageGeometry.cssPx(r.x()), PageGeometry.cssPx(r.y()), PageGeometry.cssPx(r.w()), PageGeometry.cssPx(r.h())};
    }
}
