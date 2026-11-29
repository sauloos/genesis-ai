package ai.genesisbrands.fulfilment.render;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Calendar;

/**
 * Makes the browser's PDF a print file: keeps one page, sets the PDF page boxes from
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
            PDPage page = doc.getPage(0);
            float[] media = g.pdfBox(g.page());
            page.setMediaBox(rect(media));
            page.setCropBox(rect(media));
            page.setBleedBox(rect(g.pdfBox(g.bleedBox())));
            page.setTrimBox(rect(g.pdfBox(g.trim())));
            page.setArtBox(rect(g.pdfBox(g.safeArea())));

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

            ByteArrayOutputStream out = new ByteArrayOutputStream(pdf.length + 1024);
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("Could not finish the print PDF: " + e.getMessage(), e);
        }
    }

    private static PDRectangle rect(float[] b) {
        return new PDRectangle(b[0], b[1], b[2], b[3]);
    }
}
