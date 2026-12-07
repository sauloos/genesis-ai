package ai.genesisbrands.fulfilment.render;

import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackagePartName;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.Document;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageMar;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPageSz;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSectPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STPageOrientation;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The office renderer of the layout engine: a Word template (.docx) for a kind, written with
 * Apache POI's XWPF. Like the HTML layouts, it is keyed by kind. A kind's {@link Template} says
 * what goes into the document's real header, footer and body; this class owns what every Word
 * template shares: the A4 page, the {@code Normal}, {@code Heading 1} and {@code Heading 2}
 * styles in the brand's fonts and palette, the font table with its named fallbacks, and the
 * document properties. A new kind (an invoice, a quote) is one more {@link Template} bean.
 * <p>
 * The brand lives in Word's own header and footer parts, which repeat on every page and sit in
 * the page margins, so they never take writing space. The body is left to the writer.
 */
@Component
public class DocxWriter {

    public static final String MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    /** What one template needs: the brand, the designer's content and the logo as a PNG (null: type the name instead). */
    public record Input(BrandTokens brand, LayoutContent content, byte[] logoPng, double logoAspect) {}

    /** One kind's document: fills the header, footer and body of a document that already has its page and styles. */
    public interface Template {
        /** The asset kind this builds ({@code letterhead}). */
        String kind();

        /** A file name for the download, without extension. */
        default String fileName(BrandTokens brand) {
            return brand.name() + " " + kind();
        }

        /** The page margins in millimetres. */
        default Margins margins() {
            return Margins.A4_LETTER;
        }

        void build(XWPFDocument doc, Input in) throws IOException;
    }

    /** Page margins and the distances of the header and footer from the page edge, in millimetres. */
    public record Margins(double top, double bottom, double left, double right, double header, double footer) {
        public static final Margins A4_LETTER = new Margins(34, 25, 25, 25, 12, 10);

        /** The text width between the side margins, in twips. */
        public int textWidthTwips() {
            return twips(210 - left - right);
        }
    }

    private final Map<String, Template> templates = new LinkedHashMap<>();

    public DocxWriter(List<Template> templates) {
        for (Template t : templates) this.templates.put(norm(t.kind()), t);
    }

    static String norm(String kind) {
        return kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** True when a Word template exists for the kind. */
    public boolean supports(String kind) {
        return templates.containsKey(norm(kind));
    }

    public Set<String> kinds() {
        return templates.keySet();
    }

    public String fileName(String kind, BrandTokens brand) {
        return template(kind).fileName(brand);
    }

    private Template template(String kind) {
        Template t = templates.get(norm(kind));
        if (t == null) throw new IllegalArgumentException("No Word template for " + kind);
        return t;
    }

    /** The finished .docx for a kind. */
    public byte[] write(String kind, BrandTokens brand, LayoutContent content, byte[] logoPng, double logoAspect) {
        Template t = template(kind);
        try (XWPFDocument doc = new XWPFDocument()) {
            applyStyles(doc, brand);
            Margins m = t.margins();
            // The body first (one empty paragraph), then the section that sizes the page and holds the header/footer.
            doc.createParagraph();
            page(doc, m);
            addFontTable(doc, brand);
            var core = doc.getProperties().getCoreProperties();
            core.setTitle(brand.name() + " " + t.kind());
            core.setCreator(brand.name());
            t.build(doc, new Input(brand, content, logoPng, logoAspect));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not write the Word template: " + e.getMessage(), e);
        }
    }

    // ---- Shared pieces -----------------------------------------------------------------------

    static int twips(double mm) {
        return (int) Math.round(mm / 25.4 * 1440);
    }

    /** A4 portrait with the template's margins. */
    private static void page(XWPFDocument doc, Margins m) {
        CTSectPr sect = doc.getDocument().getBody().isSetSectPr() ? doc.getDocument().getBody().getSectPr()
            : doc.getDocument().getBody().addNewSectPr();
        CTPageSz size = sect.isSetPgSz() ? sect.getPgSz() : sect.addNewPgSz();
        size.setW(BigInteger.valueOf(11906));
        size.setH(BigInteger.valueOf(16838));
        size.setOrient(STPageOrientation.PORTRAIT);
        CTPageMar mar = sect.isSetPgMar() ? sect.getPgMar() : sect.addNewPgMar();
        mar.setTop(BigInteger.valueOf(twips(m.top())));
        mar.setBottom(BigInteger.valueOf(twips(m.bottom())));
        mar.setLeft(BigInteger.valueOf(twips(m.left())));
        mar.setRight(BigInteger.valueOf(twips(m.right())));
        mar.setHeader(BigInteger.valueOf(twips(m.header())));
        mar.setFooter(BigInteger.valueOf(twips(m.footer())));
        mar.setGutter(BigInteger.ZERO);
    }

    private static final Set<String> SERIF = Set.of("fraunces", "playfair display", "merriweather", "lora", "georgia", "times new roman",
        "garamond", "eb garamond", "cormorant", "cormorant garamond", "libre baskerville", "baskerville", "pt serif", "source serif pro",
        "source serif", "dm serif display", "dm serif text", "crimson text", "crimson pro", "bitter", "noto serif", "cardo", "spectral",
        "playfair", "abril fatface", "cinzel", "bodoni moda", "roboto slab", "zilla slab", "domine", "vollkorn", "old standard tt");

    /** The widely installed font a missing brand font falls back to: Georgia for a serif, Arial for the rest. */
    static String fallback(String font) {
        String f = font.toLowerCase(Locale.ROOT);
        return SERIF.contains(f) || f.contains("serif") && !f.contains("sans") ? "Georgia" : "Arial";
    }

    /** A colour that reads on white paper at body size: the wanted one, else the dark neutral. */
    static String readable(String wanted, String otherwise, double minContrast) {
        return Colours.contrast("#ffffff", wanted) >= minContrast ? wanted : otherwise;
    }

    static String hex(String colour) {
        return colour.startsWith("#") ? colour.substring(1).toUpperCase(Locale.ROOT) : colour.toUpperCase(Locale.ROOT);
    }

    /** Normal, Heading 1 and Heading 2 in the brand's fonts and palette, plus the Header and Footer styles. */
    private static void applyStyles(XWPFDocument doc, BrandTokens t) throws IOException {
        String body = t.bodyFont(), head = t.headingFont();
        String inkColour = readable(t.neutral(), "#1a1a1a", 7);
        String h1Colour = readable(t.primary(), inkColour, 3);
        String ink = hex(inkColour), h1 = hex(h1Colour), h2 = hex(readable(t.secondary(), h1Colour, 3));
        String xml = "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"" + body + "\" w:hAnsi=\"" + body + "\" w:eastAsia=\"" + body
            + "\" w:cs=\"" + body + "\"/><w:sz w:val=\"21\"/><w:szCs w:val=\"21\"/><w:lang w:val=\"en-GB\" w:eastAsia=\"en-GB\" w:bidi=\"ar-SA\"/></w:rPr></w:rPrDefault>"
            + "<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"276\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
            + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/>"
            + "<w:rPr><w:color w:val=\"" + ink + "\"/></w:rPr></w:style>"
            + "<w:style w:type=\"character\" w:default=\"1\" w:styleId=\"DefaultParagraphFont\"><w:name w:val=\"Default Paragraph Font\"/>"
            + "<w:uiPriority w:val=\"1\"/><w:semiHidden/><w:unhideWhenUsed/></w:style>"
            + "<w:style w:type=\"table\" w:default=\"1\" w:styleId=\"TableNormal\"><w:name w:val=\"Normal Table\"/><w:uiPriority w:val=\"99\"/>"
            + "<w:semiHidden/><w:unhideWhenUsed/><w:tblPr><w:tblInd w:w=\"0\" w:type=\"dxa\"/><w:tblCellMar><w:top w:w=\"0\" w:type=\"dxa\"/>"
            + "<w:left w:w=\"108\" w:type=\"dxa\"/><w:bottom w:w=\"0\" w:type=\"dxa\"/><w:right w:w=\"108\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr></w:style>"
            + "<w:style w:type=\"numbering\" w:default=\"1\" w:styleId=\"NoList\"><w:name w:val=\"No List\"/><w:uiPriority w:val=\"99\"/>"
            + "<w:semiHidden/><w:unhideWhenUsed/></w:style>"
            + heading("Heading1", "heading 1", 0, 360, 120, 36, head, h1, "Normal")
            + heading("Heading2", "heading 2", 1, 240, 80, 28, head, h2, "Normal")
            + "<w:style w:type=\"paragraph\" w:styleId=\"Header\"><w:name w:val=\"header\"/><w:basedOn w:val=\"Normal\"/><w:uiPriority w:val=\"99\"/>"
            + "<w:unhideWhenUsed/><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Footer\"><w:name w:val=\"footer\"/><w:basedOn w:val=\"Normal\"/><w:uiPriority w:val=\"99\"/>"
            + "<w:unhideWhenUsed/><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:style>"
            + "</w:styles>";
        XWPFStyles styles = doc.createStyles();
        try {
            styles.setStyles(org.openxmlformats.schemas.wordprocessingml.x2006.main.StylesDocument.Factory.parse(xml).getStyles());
        } catch (org.apache.xmlbeans.XmlException e) {
            throw new IOException("Bad styles: " + e.getMessage(), e);
        }
    }

    private static String heading(String id, String name, int level, int before, int after, int halfPts, String font, String colour, String next) {
        return "<w:style w:type=\"paragraph\" w:styleId=\"" + id + "\"><w:name w:val=\"" + name + "\"/><w:basedOn w:val=\"Normal\"/>"
            + "<w:next w:val=\"" + next + "\"/><w:uiPriority w:val=\"9\"/><w:qFormat/><w:pPr><w:keepNext/><w:keepLines/>"
            + "<w:spacing w:before=\"" + before + "\" w:after=\"" + after + "\" w:line=\"240\" w:lineRule=\"auto\"/><w:outlineLvl w:val=\"" + level + "\"/></w:pPr>"
            + "<w:rPr><w:rFonts w:ascii=\"" + font + "\" w:hAnsi=\"" + font + "\" w:eastAsia=\"" + font + "\" w:cs=\"" + font + "\"/>"
            + "<w:b/><w:bCs/><w:color w:val=\"" + colour + "\"/><w:sz w:val=\"" + halfPts + "\"/><w:szCs w:val=\"" + halfPts + "\"/></w:rPr></w:style>";
    }

    /**
     * Word's font table names a stand-in for each brand font ({@code w:altName}, plus its family),
     * so a machine without the font shows Georgia or Arial instead of an arbitrary default.
     */
    private static void addFontTable(XWPFDocument doc, BrandTokens t) throws IOException {
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
            + "<w:fonts xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">");
        java.util.Set<String> done = new java.util.LinkedHashSet<>();
        for (String f : new String[]{t.bodyFont(), t.headingFont()}) {
            if (!done.add(f)) continue;
            String alt = fallback(f);
            x.append("<w:font w:name=\"").append(f).append("\"><w:altName w:val=\"").append(alt).append("\"/><w:family w:val=\"")
                .append("Georgia".equals(alt) ? "roman" : "swiss").append("\"/><w:pitch w:val=\"variable\"/></w:font>");
        }
        for (String f : new String[]{"Georgia", "Arial"}) {
            if (done.add(f)) {
                x.append("<w:font w:name=\"").append(f).append("\"><w:family w:val=\"").append("Georgia".equals(f) ? "roman" : "swiss")
                    .append("\"/><w:pitch w:val=\"variable\"/></w:font>");
            }
        }
        x.append("</w:fonts>");
        try {
            PackagePartName name = PackagingURIHelper.createPartName("/word/fontTable.xml");
            PackagePart part = doc.getPackage().createPart(name,
                "application/vnd.openxmlformats-officedocument.wordprocessingml.fontTable+xml");
            try (OutputStream os = part.getOutputStream()) {
                os.write(x.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            doc.getPackagePart().addRelationship(name, TargetMode.INTERNAL,
                "http://schemas.openxmlformats.org/officeDocument/2006/relationships/fontTable");
        } catch (org.apache.poi.openxml4j.exceptions.InvalidFormatException e) {
            throw new IOException("Bad font table part: " + e.getMessage(), e);
        }
    }

    /** An inline picture {@code heightMm} high (and no wider than {@code maxWidthMm}) in a run. */
    static void picture(XWPFRun run, byte[] png, double aspect, double heightMm, double maxWidthMm, String name) throws Exception {
        double w = Math.min(maxWidthMm, heightMm * aspect), h = w / aspect;
        run.addPicture(new ByteArrayInputStream(png), Document.PICTURE_TYPE_PNG, name,
            (int) Math.round(w / 25.4 * Units.EMU_PER_INCH), (int) Math.round(h / 25.4 * Units.EMU_PER_INCH));
    }

    /** Font, size in points (halves allowed), colour and weight of a run. */
    static void style(XWPFRun run, String font, double pts, String colour, boolean bold) {
        run.setFontFamily(font);
        run.setColor(hex(colour));
        run.setBold(bold);
        var rpr = run.getCTR().isSetRPr() ? run.getCTR().getRPr() : run.getCTR().addNewRPr();
        BigInteger half = BigInteger.valueOf(Math.round(pts * 2));
        (rpr.sizeOfSzArray() > 0 ? rpr.getSzArray(0) : rpr.addNewSz()).setVal(half);
        (rpr.sizeOfSzCsArray() > 0 ? rpr.getSzCsArray(0) : rpr.addNewSzCs()).setVal(half);
    }

    static XWPFParagraph firstOrNew(java.util.List<XWPFParagraph> existing, java.util.function.Supplier<XWPFParagraph> make) {
        return existing.isEmpty() ? make.get() : existing.get(0);
    }
}
