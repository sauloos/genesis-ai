package ai.genesisbrands.fulfilment.render;

import org.apache.poi.xwpf.usermodel.ParagraphAlignment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFFooter;
import org.apache.poi.xwpf.usermodel.XWPFHeader;
import org.apache.poi.xwpf.model.XWPFHeaderFooterPolicy;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTPPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTSpacing;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblLayoutType;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblPr;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTTblWidth;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STBorder;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STLineSpacingRule;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblLayoutType;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTblWidth;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STVerticalJc;
import org.springframework.stereotype.Component;

import java.math.BigInteger;

/**
 * The letterhead as a Word template: the logo, the name and descriptor and an accent rule in the
 * header, the real contact lines in the footer, and an empty body in {@code Normal}. The header and
 * footer are Word's own parts, so they repeat on every page and live in the margins.
 */
@Component
public class LetterheadDocx implements DocxWriter.Template {

    @Override
    public String kind() {
        return "letterhead";
    }

    @Override
    public String fileName(BrandTokens brand) {
        return brand.name() + " letterhead";
    }

    @Override
    public void build(XWPFDocument doc, DocxWriter.Input in) throws java.io.IOException {
        BrandTokens t = in.brand();
        LetterheadBand.Text text = LetterheadBand.textOf(t, in.content() == null ? null : in.content().contact());
        XWPFHeaderFooterPolicy policy = doc.createHeaderFooterPolicy();
        try {
            header(policy.createHeader(XWPFHeaderFooterPolicy.DEFAULT), t, text, in, doc);
            footer(policy.createFooter(XWPFHeaderFooterPolicy.DEFAULT), t, text);
        } catch (java.io.IOException e) {
            throw e;
        } catch (Exception e) {
            throw new java.io.IOException("Could not write the letterhead's header: " + e.getMessage(), e);
        }
    }

    private void header(XWPFHeader header, BrandTokens t, LetterheadBand.Text text, DocxWriter.Input in, XWPFDocument doc) throws Exception {
        int width = DocxWriter.Margins.A4_LETTER.textWidthTwips();
        // Word puts one empty paragraph in a new header; it becomes a hair-thin spacer above the table.
        XWPFParagraph spacer = DocxWriter.firstOrNew(header.getParagraphs(), header::createParagraph);
        exact(spacer, 20);

        XWPFTable table = header.createTable(1, 2);
        noBorders(table, width);
        XWPFTableRow row = table.getRow(0);
        int leftW = (int) (width * 0.5), rightW = width - leftW;
        XWPFTableCell left = row.getCell(0), right = row.getCell(1);
        cellWidth(left, leftW);
        cellWidth(right, rightW);

        XWPFParagraph lp = left.getParagraphs().get(0);
        lp.setStyle("Header");
        XWPFRun lr = lp.createRun();
        if (in.logoPng() != null && in.logoAspect() > 0) {
            DocxWriter.picture(lr, in.logoPng(), in.logoAspect(), LetterheadBand.LOGO_MM, LetterheadBand.LOGO_MAX_W_MM,
                t.name() + " logo");
        } else {
            // No raster logo: the name stands in, typed in the heading font.
            DocxWriter.style(lr, t.headingFont(), 16, LetterheadBand.nameColour(t), true);
            lr.setText(text.name());
        }

        XWPFParagraph rp = right.getParagraphs().get(0);
        rp.setStyle("Header");
        rp.setAlignment(ParagraphAlignment.RIGHT);
        if (in.logoPng() != null && in.logoAspect() > 0) {
            XWPFRun name = rp.createRun();
            DocxWriter.style(name, t.headingFont(), 13, LetterheadBand.nameColour(t), true);
            name.setText(text.name());
            if (text.descriptor() != null) {
                XWPFParagraph dp = right.addParagraph();
                dp.setStyle("Header");
                dp.setAlignment(ParagraphAlignment.RIGHT);
                XWPFRun d = dp.createRun();
                DocxWriter.style(d, t.bodyFont(), 8, t.neutral(), false);
                d.setText(text.descriptor());
            }
        } else if (text.descriptor() != null) {
            XWPFRun d = rp.createRun();
            DocxWriter.style(d, t.bodyFont(), 8, t.neutral(), false);
            d.setText(text.descriptor());
        }

        // The accent rule: a paragraph after the table (Word wants one there) with only a bottom border.
        XWPFParagraph rule = header.createParagraph();
        rule.setStyle("Header");
        exact(rule, 60);
        border(rule, true, LetterheadBand.ruleColour(t), 6, 1);
    }

    private void footer(XWPFFooter footer, BrandTokens t, LetterheadBand.Text text) {
        boolean first = true;
        java.util.List<String> lines = text.footerLines();
        XWPFParagraph p = DocxWriter.firstOrNew(footer.getParagraphs(), footer::createParagraph);
        p.setStyle("Footer");
        if (lines.isEmpty()) {
            exact(p, 20);
            return;
        }
        for (String line : lines) {
            if (!first) {
                p = footer.createParagraph();
                p.setStyle("Footer");
            }
            if (first) border(p, false, LetterheadBand.ruleColour(t), 4, 4);
            XWPFRun r = p.createRun();
            DocxWriter.style(r, t.bodyFont(), 7.5, t.neutral(), false);
            r.setText(line);
            first = false;
        }
    }

    // ---- Small Word helpers ------------------------------------------------------------------

    /** Fixes a paragraph's line height (twentieths of a point) and removes its spacing. */
    static void exact(XWPFParagraph p, int twentiethsOfPoint) {
        CTPPr ppr = p.getCTP().isSetPPr() ? p.getCTP().getPPr() : p.getCTP().addNewPPr();
        CTSpacing sp = ppr.isSetSpacing() ? ppr.getSpacing() : ppr.addNewSpacing();
        sp.setBefore(BigInteger.ZERO);
        sp.setAfter(BigInteger.ZERO);
        sp.setLine(BigInteger.valueOf(twentiethsOfPoint));
        sp.setLineRule(STLineSpacingRule.EXACT);
    }

    /** A single rule on one side of a paragraph; {@code size} in eighths of a point, {@code space} in points. */
    static void border(XWPFParagraph p, boolean bottom, String colour, int size, int space) {
        CTPPr ppr = p.getCTP().isSetPPr() ? p.getCTP().getPPr() : p.getCTP().addNewPPr();
        var bdr = ppr.isSetPBdr() ? ppr.getPBdr() : ppr.addNewPBdr();
        CTBorder b = bottom ? bdr.addNewBottom() : bdr.addNewTop();
        b.setVal(STBorder.SINGLE);
        b.setSz(BigInteger.valueOf(size));
        b.setSpace(BigInteger.valueOf(space));
        b.setColor(DocxWriter.hex(colour));
    }

    private static void noBorders(XWPFTable table, int widthTwips) {
        table.setTopBorder(XWPFTable.XWPFBorderType.NONE, 0, 0, "auto");
        table.setBottomBorder(XWPFTable.XWPFBorderType.NONE, 0, 0, "auto");
        table.setLeftBorder(XWPFTable.XWPFBorderType.NONE, 0, 0, "auto");
        table.setRightBorder(XWPFTable.XWPFBorderType.NONE, 0, 0, "auto");
        table.setInsideHBorder(XWPFTable.XWPFBorderType.NONE, 0, 0, "auto");
        table.setInsideVBorder(XWPFTable.XWPFBorderType.NONE, 0, 0, "auto");
        CTTblPr pr = table.getCTTbl().getTblPr();
        CTTblWidth w = pr.isSetTblW() ? pr.getTblW() : pr.addNewTblW();
        w.setType(STTblWidth.DXA);
        w.setW(BigInteger.valueOf(widthTwips));
        CTTblLayoutType layout = pr.isSetTblLayout() ? pr.getTblLayout() : pr.addNewTblLayout();
        layout.setType(STTblLayoutType.FIXED);
        // Cells sit flush with the text margin, so the logo lines up with the body text below.
        var mar = pr.isSetTblCellMar() ? pr.getTblCellMar() : pr.addNewTblCellMar();
        for (var side : new CTTblWidth[]{mar.isSetLeft() ? mar.getLeft() : mar.addNewLeft(), mar.isSetRight() ? mar.getRight() : mar.addNewRight()}) {
            side.setType(STTblWidth.DXA);
            side.setW(BigInteger.ZERO);
        }
    }

    private static void cellWidth(XWPFTableCell cell, int twips) {
        cell.setWidth(Integer.toString(twips));
        var pr = cell.getCTTc().isSetTcPr() ? cell.getCTTc().getTcPr() : cell.getCTTc().addNewTcPr();
        (pr.isSetVAlign() ? pr.getVAlign() : pr.addNewVAlign()).setVal(STVerticalJc.CENTER);
    }
}
