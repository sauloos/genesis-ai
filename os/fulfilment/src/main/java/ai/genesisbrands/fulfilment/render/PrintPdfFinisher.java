package ai.genesisbrands.fulfilment.render;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.multipdf.LayerUtility;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.util.Matrix;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Makes the browser's PDF a print file: keeps one page (sides are joined by {@link #merge}), sets the PDF page boxes from
 * {@link PageGeometry} (MediaBox the full page, BleedBox the bleed, TrimBox the trim, so a
 * printer's prepress reads the cut line), and records the colour intent in the document info.
 * <p>
 * The browser draws in RGB. The CMYK note ({@code ColourIntent}) tells prepress to convert; an
 * embedded output intent (ICC profile, PDF/X) is deferred.
 */
public final class PrintPdfFinisher {

    private PrintPdfFinisher() {}

    public static byte[] finish(byte[] pdf, PageGeometry g, PrintSpec spec, String title) {
        try (PDDocument doc = PDDocument.load(pdf)) {
            while (doc.getNumberOfPages() > 1) doc.removePage(doc.getNumberOfPages() - 1);
            boxes(doc.getPage(0), g);
            info(doc, g, spec, title);
            return save(doc, pdf.length + 1024);
        } catch (IOException e) {
            throw new IllegalStateException("Could not finish the print PDF: " + e.getMessage(), e);
        }
    }

    /**
     * One side made of folded panels, as one page: each panel's finished PDF (same page height
     * as the side, rendered on its own) is placed as a vector form at its offset and clipped to its
     * column, which runs into the bleed only at the outer edges. The side gets its own crop marks,
     * plus dashed fold marks in the slug where panels meet.
     *
     * @param panelPdfs one finished single-page PDF per panel, left to right
     * @param panels    each panel's geometry (trim = the panel)
     * @param offsets   each panel's left edge from the side's trim edge, in mm
     */
    public static byte[] stitch(List<byte[]> panelPdfs, List<PageGeometry> panels, List<Double> offsets,
                                PageGeometry face, PrintSpec spec, String title) {
        List<PDDocument> sources = new ArrayList<>();
        try (PDDocument out = new PDDocument()) {
            PDPage page = new PDPage(rect(face.pdfBox(face.page())));
            out.addPage(page);
            boxes(page, face);
            LayerUtility layers = new LayerUtility(out);
            float k = (float) (PageGeometry.PT_PER_INCH / PageGeometry.MM_PER_INCH);
            try (PDPageContentStream cs = new PDPageContentStream(out, page)) {
                int last = panelPdfs.size() - 1;
                for (int i = 0; i <= last; i++) {
                    PDDocument src = PDDocument.load(panelPdfs.get(i));
                    sources.add(src);
                    PDFormXObject form = layers.importPageAsForm(src, 0);
                    PageGeometry p = panels.get(i);
                    double target = face.trim().x() + offsets.get(i);
                    double left = i == 0 ? face.bleedBox().x() : target;
                    double right = i == last ? face.bleedBox().right() : target + p.trimW();
                    float[] clip = face.pdfBox(new PageGeometry.Rect(left, face.bleedBox().y(), right - left, face.bleedBox().h()));
                    cs.saveGraphicsState();
                    cs.addRect(clip[0], clip[1], clip[2], clip[3]);
                    cs.clip();
                    float dy = (float) ((face.pageH() - p.pageH()) * k);   // align bottoms (same height in practice)
                    cs.transform(Matrix.getTranslateInstance((float) ((target - p.trim().x()) * k), dy));
                    cs.drawForm(form);
                    cs.restoreGraphicsState();
                }
                if (face.marks()) {
                    cs.setStrokingColor(0f, 0f, 0f);
                    cs.setLineWidth(0.25f);
                    for (PageGeometry.Line l : face.cropMarks()) line(cs, face, l, k);
                    cs.setLineDashPattern(new float[]{1.5f, 1.5f}, 0);
                    double top = face.bleedBox().y(), bottom = face.bleedBox().bottom();
                    for (int i = 1; i <= last; i++) {
                        double x = face.trim().x() + offsets.get(i);
                        line(cs, face, new PageGeometry.Line(x, top - PageGeometry.MARK_GAP, x, top - PageGeometry.MARK_GAP - PageGeometry.MARK_LENGTH), k);
                        line(cs, face, new PageGeometry.Line(x, bottom + PageGeometry.MARK_GAP, x, bottom + PageGeometry.MARK_GAP + PageGeometry.MARK_LENGTH), k);
                    }
                }
            }
            info(out, face, spec, title);
            return save(out, 64 * 1024);
        } catch (IOException e) {
            throw new IllegalStateException("Could not join the folded panels: " + e.getMessage(), e);
        } finally {
            for (PDDocument d : sources) {
                try { d.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** Finished single-side PDFs as one print file, one page per side in order. */
    public static byte[] merge(List<byte[]> sides, PageGeometry g, PrintSpec spec, String title) {
        if (sides.size() == 1) return sides.get(0);
        List<PDDocument> sources = new ArrayList<>();
        try (PDDocument out = new PDDocument()) {
            for (byte[] side : sides) {
                PDDocument src = PDDocument.load(side);
                sources.add(src);
                out.importPage(src.getPage(0));
            }
            info(out, g, spec, title);
            return save(out, sides.stream().mapToInt(b -> b.length).sum() + 4096);
        } catch (IOException e) {
            throw new IllegalStateException("Could not join the sides into one PDF: " + e.getMessage(), e);
        } finally {
            for (PDDocument d : sources) {
                try { d.close(); } catch (IOException ignored) { }
            }
        }
    }

    private static void line(PDPageContentStream cs, PageGeometry g, PageGeometry.Line l, float k) throws IOException {
        cs.moveTo((float) (l.x1() * k), (float) ((g.pageH() - l.y1()) * k));
        cs.lineTo((float) (l.x2() * k), (float) ((g.pageH() - l.y2()) * k));
        cs.stroke();
    }

    private static void boxes(PDPage page, PageGeometry g) {
        float[] media = g.pdfBox(g.page());
        page.setMediaBox(rect(media));
        page.setCropBox(rect(media));
        page.setBleedBox(rect(g.pdfBox(g.bleedBox())));
        page.setTrimBox(rect(g.pdfBox(g.trim())));
        page.setArtBox(rect(g.pdfBox(g.safeArea())));
    }

    private static void info(PDDocument doc, PageGeometry g, PrintSpec spec, String title) {
        PDDocumentInformation info = doc.getDocumentInformation();
        info.setTitle(title);
        info.setCreator("Genesis layout engine");
        info.setProducer("Genesis layout engine (Chromium + PDFBox)");
        info.setCreationDate(Calendar.getInstance());
        info.setSubject(String.format(java.util.Locale.ROOT, "Trim %.2f x %.2f mm, bleed %.2f mm, safe %.2f mm",
            g.trimW(), g.trimH(), g.bleed(), g.safe()));
        info.setKeywords("trim, bleed, " + spec.colourMode() + (g.marks() ? ", crop marks" : ""));
        info.setCustomMetadataValue("ColourIntent", "CMYK".equalsIgnoreCase(spec.colourMode())
            ? "CMYK; RGB source, convert at prepress" : spec.colourMode());
        info.setCustomMetadataValue("TargetDpi", Integer.toString(spec.dpi()));
        doc.setDocumentInformation(info);   // Chromium's PDF may have no Info dictionary to attach to
    }

    private static byte[] save(PDDocument doc, int size) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(size);
        doc.save(out);
        return out.toByteArray();
    }

    private static PDRectangle rect(float[] b) {
        return new PDRectangle(b[0], b[1], b[2], b[3]);
    }
}
