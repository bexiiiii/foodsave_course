package kz.foodsave.shared.export;

import com.lowagie.text.Document;
import com.lowagie.text.pdf.PdfContentByte;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Рамка каждой страницы: логотип FoodSave и подпись справа сверху,
 * снизу — дата формирования и номер страницы.
 */
public class PdfPageFrame extends PdfPageEventHelper {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm");
    private final String caption;
    private final String generated = ZonedDateTime.now(ZoneId.of("Asia/Almaty")).format(STAMP);

    /** caption — короткая подпись справа в шапке (например, «Акт сверки»), может быть null. */
    public PdfPageFrame(String caption) {
        this.caption = caption;
    }

    @Override
    public void onEndPage(PdfWriter writer, Document document) {
        PdfContentByte cb = writer.getDirectContent();
        float left = document.left();
        float right = document.right();
        float top = document.getPageSize().getHeight() - 30;

        PdfBrand.drawLogo(cb, left, top - 20, 20);
        cb.beginText();
        cb.setColorFill(PdfBrand.MUTED);
        cb.setFontAndSize(PdfBrand.regularBase(), 9);
        if (caption != null) cb.showTextAligned(PdfContentByte.ALIGN_RIGHT, caption, right, top - 8, 0);
        cb.showTextAligned(PdfContentByte.ALIGN_RIGHT, "foodsave.kz", right, top - 20, 0);
        cb.endText();

        cb.saveState();
        cb.setColorStroke(PdfBrand.LINE);
        cb.setLineWidth(0.8f);
        cb.moveTo(left, top - 30);
        cb.lineTo(right, top - 30);
        cb.stroke();
        cb.restoreState();

        cb.beginText();
        cb.setColorFill(PdfBrand.MUTED);
        cb.setFontAndSize(PdfBrand.regularBase(), 8);
        cb.showTextAligned(PdfContentByte.ALIGN_LEFT, "Сформировано " + generated, left, 22, 0);
        cb.showTextAligned(PdfContentByte.ALIGN_RIGHT, "Страница " + writer.getPageNumber(), right, 22, 0);
        cb.endText();
    }
}
