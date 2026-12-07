package ai.genesisbrands.fulfilment.render;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The files beyond the print PDF that an asset kind offers: a Word template and the header and
 * footer pictures for a letterhead. Keyed by kind, like {@link DocxWriter}; a kind with nothing
 * extra returns an empty list. Without a headless browser (an app with no Playwright) the Word
 * template still comes, with a typed name where an SVG logo would go, and the pictures come as
 * SVG only.
 */
@Service
public class OfficeFiles {

    private static final Logger log = LoggerFactory.getLogger(OfficeFiles.class);

    /** Format keys under which the extra files are stored. */
    public static final String DOCX = "docx";
    public static final String IMAGES = "header-footer";

    /** Pixels per CSS pixel for the pictures: about 290 dpi at full page width. */
    static final double IMAGE_SCALE = 3;

    /** One extra file: the stored format key, its type and the bytes. */
    public record Extra(String key, String mime, byte[] bytes) {}

    private final DocxWriter docx;
    private final ObjectProvider<HtmlPageRasterizer> rasterizer;
    private final boolean webFonts;

    public OfficeFiles(DocxWriter docx, ObjectProvider<HtmlPageRasterizer> rasterizer,
                       @Value("${genesis.fulfilment.render.web-fonts:true}") boolean webFonts) {
        this.docx = docx;
        this.rasterizer = rasterizer;
        this.webFonts = webFonts;
    }

    /** True when the kind has extra files. */
    public boolean supports(String kind) {
        return LetterheadBand.is(kind) && docx.supports(kind);
    }

    /** What a kind's stored format is called to the client, or null for the formats the library names itself. */
    public static String labelOf(String kind, String formatKey) {
        if (!LetterheadBand.is(kind)) return null;
        return switch (formatKey) {
            case DOCX -> "Word template";
            case IMAGES -> "Header & footer images";
            case "pdf" -> "Print PDF";
            default -> null;
        };
    }

    /** The order the kind's downloads are listed in; formats not named here follow. */
    public static List<String> downloadOrder(String kind) {
        return LetterheadBand.is(kind) ? List.of(DOCX, IMAGES, "pdf") : List.of();
    }

    /**
     * The extra files for one asset: {@code brand} must already carry the logo that reads on the
     * kind's ground (white paper for a letterhead) and {@code content} is the asset's stored content.
     */
    public List<Extra> make(String kind, BrandTokens brand, Map<String, Object> content) {
        if (!supports(kind)) return List.of();
        List<Extra> out = new ArrayList<>();
        LayoutContent lc = LayoutContent.from(content);
        Logo logo = logoOf(brand);
        try {
            out.add(new Extra(DOCX, DocxWriter.MIME,
                docx.write(kind, brand, lc, logo == null ? null : logo.png(), logo == null ? 0 : logo.aspect())));
        } catch (RuntimeException e) {
            log.warn("Could not write the Word template for {}: {}", brand.name(), e.getMessage());
        }
        try {
            out.add(new Extra(IMAGES, "application/zip", imagesZip(brand, lc, logo)));
        } catch (RuntimeException e) {
            log.warn("Could not write the header and footer pictures for {}: {}", brand.name(), e.getMessage());
        }
        return out;
    }

    // ---- Header and footer pictures ----------------------------------------------------------

    private byte[] imagesZip(BrandTokens brand, LayoutContent lc, Logo logo) {
        LetterheadBand.Text text = LetterheadBand.textOf(brand, lc.contact());
        double aspect = logo == null ? aspectOf(brand) : logo.aspect();
        String slug = slug(brand.name());
        HtmlPageRasterizer r = rasterizer.getIfAvailable();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (boolean header : new boolean[]{true, false}) {
                String part = header ? "header" : "footer";
                if (r != null) {
                    double h = header ? LetterheadBand.HEADER_MM : LetterheadBand.FOOTER_MM;
                    double w = PageGeometry.cssPx(LetterheadBand.PAGE_W_MM), hp = PageGeometry.cssPx(h);
                    byte[] png = r.png(LetterheadBand.standalone(brand, text, header, webFonts), (int) Math.ceil(w), (int) Math.ceil(hp),
                        IMAGE_SCALE, new double[]{0, 0, w, hp}, true);
                    put(zip, slug + "-letterhead-" + part + ".png", png);
                }
                put(zip, slug + "-letterhead-" + part + ".svg", LetterheadBand.svg(brand, text, header, aspect).getBytes(StandardCharsets.UTF_8));
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, byte[] data) throws java.io.IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    static String slug(String s) {
        String x = s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return x.isEmpty() ? "brand" : x;
    }

    // ---- The logo as a picture ---------------------------------------------------------------

    /** The logo as a transparent PNG (what Word takes) and its width over its height. */
    record Logo(byte[] png, double aspect) {}

    /** Null when the brand has no logo or it cannot be made into a picture here (then the name is typed). */
    Logo logoOf(BrandTokens t) {
        if (!t.hasLogo()) return null;
        try {
            String uri = t.logoDataUri();
            if (t.logoSvg() == null && uri != null && !uri.startsWith("data:image/svg")) {
                byte[] raw = Base64.getDecoder().decode(uri.substring(uri.indexOf(";base64,") + 8));
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(raw));
                if (img == null) return null;   // a format Java cannot read (webp)
                ByteArrayOutputStream png = new ByteArrayOutputStream();
                ImageIO.write(img, "png", png);
                return new Logo(png.toByteArray(), (double) img.getWidth() / img.getHeight());
            }
            HtmlPageRasterizer r = rasterizer.getIfAvailable();
            if (r == null) return null;
            String svg = t.logoSvg() != null ? t.logoSvg()
                : new String(Base64.getDecoder().decode(uri.substring(uri.indexOf(";base64,") + 8)), StandardCharsets.UTF_8);
            double aspect = svgAspect(svg);
            int h = 200, w = Math.max(1, (int) Math.round(h * aspect));
            String html = "<!doctype html><html><body style=\"margin:0;background:transparent\"><div style=\"width:" + w + "px;height:" + h
                + "px\"><style>svg{display:block;width:100%;height:100%}</style>" + svg + "</div></body></html>";
            return new Logo(r.png(html, w, h, 3, new double[]{0, 0, w, h}, true), aspect);
        } catch (java.io.IOException | RuntimeException e) {
            log.warn("Could not turn the logo into a picture: {}", e.getMessage());
            return null;
        }
    }

    private static final Pattern VIEWBOX = Pattern.compile("viewBox\\s*=\\s*\"\\s*[-0-9.eE]+[ ,]+[-0-9.eE]+[ ,]+([0-9.eE]+)[ ,]+([0-9.eE]+)\\s*\"");
    private static final Pattern WIDTH = Pattern.compile("<svg[^>]*\\swidth\\s*=\\s*\"([0-9.]+)(?:px)?\"");
    private static final Pattern HEIGHT = Pattern.compile("<svg[^>]*\\sheight\\s*=\\s*\"([0-9.]+)(?:px)?\"");

    /** Width over height of an SVG, from its viewBox or its size; 1 when it says neither. */
    static double svgAspect(String svg) {
        try {
            Matcher m = VIEWBOX.matcher(svg);
            if (m.find()) {
                double w = Double.parseDouble(m.group(1)), h = Double.parseDouble(m.group(2));
                if (w > 0 && h > 0) return w / h;
            }
            Matcher w = WIDTH.matcher(svg), h = HEIGHT.matcher(svg);
            if (w.find() && h.find()) {
                double a = Double.parseDouble(w.group(1)), b = Double.parseDouble(h.group(1));
                if (a > 0 && b > 0) return a / b;
            }
        } catch (NumberFormatException ignored) {
            // fall through to a square
        }
        return 1;
    }

    /** The logo's aspect without drawing it, for the SVG pictures. */
    private static double aspectOf(BrandTokens t) {
        try {
            if (t.logoSvg() != null) return svgAspect(t.logoSvg());
            String uri = t.logoDataUri();
            if (uri == null) return 0;
            byte[] raw = Base64.getDecoder().decode(uri.substring(uri.indexOf(";base64,") + 8));
            if (uri.startsWith("data:image/svg")) return svgAspect(new String(raw, StandardCharsets.UTF_8));
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(raw));
            return img == null ? 0 : (double) img.getWidth() / img.getHeight();
        } catch (java.io.IOException | RuntimeException e) {
            return 0;
        }
    }
}
