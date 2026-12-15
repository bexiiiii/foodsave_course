package kz.foodsave.shared.export;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.Phrase;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;

import java.io.ByteArrayOutputStream;
import java.util.List;

/** Табличный PDF через OpenPDF: логотип FoodSave, кириллический шрифт, аккуратная таблица. */
public final class PdfTableRenderer {

    private PdfTableRenderer() {}

    public static byte[] toBytes(String title, List<String> header, List<List<String>> rows) {
        Document doc = new Document(PageSize.A4.rotate(), 32, 32, 76, 40);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            writer.setPageEvent(new PdfPageFrame(null));
            doc.open();

            if (title != null && !title.isBlank()) {
                Paragraph p = new Paragraph(title, PdfBrand.bold(16, PdfBrand.INK));
                p.setSpacingAfter(14);
                doc.add(p);
            }

            PdfPTable table = new PdfPTable(Math.max(header.size(), 1));
            table.setWidthPercentage(100);
            table.setHeaderRows(1);

            Font headFont = PdfBrand.bold(8.5f, PdfBrand.MUTED);
            for (String h : header) {
                PdfPCell cell = new PdfPCell(new Phrase(h == null ? "" : h, headFont));
                cell.setBackgroundColor(PdfBrand.TILE);
                cell.setBorder(Rectangle.BOTTOM);
                cell.setBorderColor(PdfBrand.LINE);
                cell.setPadding(6);
                table.addCell(cell);
            }

            Font bodyFont = PdfBrand.regular(8.5f, PdfBrand.INK);
            for (List<String> row : rows) {
                for (String c : row) {
                    PdfPCell cell = new PdfPCell(new Phrase(c == null ? "" : c, bodyFont));
                    cell.setBorder(Rectangle.BOTTOM);
                    cell.setBorderColor(PdfBrand.LINE);
                    cell.setPadding(6);
                    cell.setVerticalAlignment(Element.ALIGN_MIDDLE);
                    table.addCell(cell);
                }
            }
            doc.add(table);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("PDF render failed: " + e.getMessage(), e);
        }
    }
}
