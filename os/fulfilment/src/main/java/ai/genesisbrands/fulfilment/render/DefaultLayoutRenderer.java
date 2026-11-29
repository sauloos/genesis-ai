package ai.genesisbrands.fulfilment.render;

import ai.genesisbrands.fulfilment.LayoutRenderer;
import ai.genesisbrands.fulfilment.PrintTemplate;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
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

    /** Every output of one layout. {@code pdf}, {@code previewPng} and {@code printPng} may be null. */
    public record RenderSet(String html, byte[] pdf, byte[] previewPng, byte[] printPng, PrintSpec spec, LayoutFamily family) {}

    /** True when this app can produce PDF and PNG, not only HTML. */
    public boolean canRasterize() {
        return rasterizer.getIfAvailable() != null;
    }

    @Override
    public Rendered render(RenderRequest req) {
        Prepared p = prepare(req.template(), req.brandTokens(), req.content(), req.proof());
        return switch (req.format()) {
            case HTML -> new Rendered("text/html", p.html.getBytes(StandardCharsets.UTF_8));
            case PDF -> new Rendered("application/pdf", pdf(p));
            case PNG -> new Rendered("image/png", preview(p));
        };
    }

    /** All outputs at once (one composition, shared by each format). */
    public RenderSet renderAll(PrintTemplate template, Map<String, Object> brandTokens, Map<String, Object> content, boolean proof) {
        Prepared p = prepare(template, brandTokens, content, proof);
        if (!canRasterize()) return new RenderSet(p.html, null, null, null, p.spec, p.family);
        byte[] printPng = null;
        if (p.spec.rasterPrintFile() && !proof) printPng = printPng(p);
        return new RenderSet(p.html, pdf(p), preview(p), printPng, p.spec, p.family);
    }

    private record Prepared(String html, PrintSpec spec, PageGeometry geometry, LayoutFamily family, String label) {}

    private Prepared prepare(PrintTemplate template, Map<String, Object> brandTokens, Map<String, Object> content, boolean proof) {
        if (template == null) throw new IllegalArgumentException("A template is required");
        PrintSpec spec = PrintSpec.parse(template.getPrintSpecJson(), mapper);
        PageGeometry g = PageGeometry.of(spec, proof);
        LayoutFamily family = LayoutFamily.parse(spec.layout());
        if (family == null) {
            family = kinds.find(template.getAssetKind()).map(AssetKindCatalog.AssetKind::family).orElse(LayoutFamily.POSTER);
        }
        String label = template.getName() != null ? template.getName() : String.valueOf(template.getAssetKind());
        String html = LayoutComposer.compose(new LayoutComposer.Composition(spec, g, family, BrandTokens.fromMap(brandTokens),
            LayoutContent.from(content), proof, webFonts, label));
        return new Prepared(html, spec, g, family, label);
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

    private byte[] preview(Prepared p) {
        PageGeometry g = p.geometry;
        PageGeometry.Rect region = g.marks() ? g.page() : g.trim();
        double scale = g.previewScale(region, PREVIEW_PX);
        return raster().png(p.html, g.viewportW(), g.viewportH(), scale, clip(region), p.spec.transparent());
    }

    private byte[] printPng(Prepared p) {
        PageGeometry g = p.geometry;
        PageGeometry.Rect region = g.bleedBox();
        double scale = g.printScale(p.spec.dpi());
        double longest = Math.max(PageGeometry.cssPx(region.w()), PageGeometry.cssPx(region.h())) * scale;
        if (longest > MAX_PRINT_PX) scale *= MAX_PRINT_PX / longest;
        return raster().png(p.html, g.viewportW(), g.viewportH(), scale, clip(region), p.spec.transparent());
    }

    private static double[] clip(PageGeometry.Rect r) {
        return new double[]{PageGeometry.cssPx(r.x()), PageGeometry.cssPx(r.y()), PageGeometry.cssPx(r.w()), PageGeometry.cssPx(r.h())};
    }
}
