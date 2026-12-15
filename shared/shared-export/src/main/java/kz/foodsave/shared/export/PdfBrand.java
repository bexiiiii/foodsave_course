package kz.foodsave.shared.export;

import com.lowagie.text.Font;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfContentByte;

import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * Фирменные шрифты и логотип FoodSave для PDF.
 *
 * <p>Встроенные шрифты PDF (Helvetica) не содержат кириллицы и знака ₸ —
 * русский текст в них пропадает. Поэтому встраиваем Lato из ресурсов.</p>
 */
public final class PdfBrand {

    public static final Color INK = new Color(0x18, 0x1d, 0x27);
    public static final Color MUTED = new Color(0x71, 0x76, 0x80);
    public static final Color LINE = new Color(0xe9, 0xea, 0xeb);
    public static final Color TILE = new Color(0xfa, 0xfa, 0xfa);
    public static final Color GREEN = new Color(0x40, 0x91, 0x6c);
    public static final Color GREEN_SOFT = new Color(0xf0, 0xfa, 0xf3);
    public static final Color DARK_GREEN = new Color(0x05, 0x47, 0x2a);
    public static final Color LEAF = new Color(0xa8, 0xda, 0x38);

    private static final BaseFont REGULAR = load("/fonts/Lato-Regular.ttf");
    private static final BaseFont BOLD = load("/fonts/Lato-Bold.ttf");

    private PdfBrand() {}

    public static Font regular(float size, Color color) { return new Font(REGULAR, size, Font.NORMAL, color); }
    public static Font bold(float size, Color color) { return new Font(BOLD, size, Font.NORMAL, color); }
    public static BaseFont boldBase() { return BOLD; }
    public static BaseFont regularBase() { return REGULAR; }

    private static BaseFont load(String path) {
        try (InputStream in = PdfBrand.class.getResourceAsStream(path)) {
            if (in == null) throw new IllegalStateException("Font not found: " + path);
            byte[] bytes = in.readAllBytes();
            return BaseFont.createFont(path.substring(path.lastIndexOf('/') + 1), BaseFont.IDENTITY_H,
                    BaseFont.EMBEDDED, true, bytes, null);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (com.lowagie.text.DocumentException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Лист FoodSave (как фавикон) размером size×size, левый нижний угол в (x, y).
     * Координаты пути — из icon.svg (viewBox 140 140 800 800), ось Y перевёрнута.
     */
    public static void drawLeaf(PdfContentByte cb, float x, float y, float size) {
        float s = size / 800f;
        float k = 0.5523f;
        java.util.function.BiFunction<Float, Float, float[]> p = (px, py) -> new float[]{x + (px - 140) * s, y + (940 - py) * s};

        cb.saveState();
        cb.setColorFill(LEAF);
        move(cb, p.apply(303f, 298f));
        line(cb, p.apply(596f, 298f));
        curve(cb, p.apply(596 + 294 * k, 298f), p.apply(890f, 592 - 294 * k), p.apply(890f, 592f));
        line(cb, p.apply(890f, 845f));
        line(cb, p.apply(540f, 845f));
        curve(cb, p.apply(540 - 237 * k, 845f), p.apply(303f, 608 + 237 * k), p.apply(303f, 608f));
        cb.closePath();
        cb.fill();

        cb.setColorStroke(DARK_GREEN);
        cb.setLineWidth(54 * s);
        cb.setLineCap(PdfContentByte.LINE_CAP_ROUND);
        cb.setLineJoin(PdfContentByte.LINE_JOIN_ROUND);
        move(cb, p.apply(869f, 615f));
        line(cb, p.apply(869f, 540f));
        curve(cb, p.apply(869f, 540 - 331 * k), p.apply(538 + 331 * k, 209f), p.apply(538f, 209f));
        line(cb, p.apply(209f, 209f));
        line(cb, p.apply(209f, 545f));
        curve(cb, p.apply(209f, 545 + 325 * k), p.apply(534 - 325 * k, 870f), p.apply(534f, 870f));
        line(cb, p.apply(866f, 870f));
        cb.stroke();

        move(cb, p.apply(540f, 515f));
        curve(cb, p.apply(700f, 575f), p.apply(840f, 720f), p.apply(866f, 866f));
        cb.stroke();
        cb.restoreState();
    }

    /** Лист + надпись «FoodSave» в одну строку; возвращает ширину логотипа. */
    public static float drawLogo(PdfContentByte cb, float x, float y, float height) {
        drawLeaf(cb, x, y, height);
        float fontSize = height * 0.72f;
        cb.beginText();
        cb.setFontAndSize(BOLD, fontSize);
        cb.setColorFill(DARK_GREEN);
        cb.setTextMatrix(x + height + height * 0.28f, y + height * 0.24f);
        cb.showText("FoodSave");
        cb.endText();
        return height * 1.28f + BOLD.getWidthPoint("FoodSave", fontSize);
    }

    private static void move(PdfContentByte cb, float[] a) { cb.moveTo(a[0], a[1]); }
    private static void line(PdfContentByte cb, float[] a) { cb.lineTo(a[0], a[1]); }
    private static void curve(PdfContentByte cb, float[] a, float[] b, float[] c) { cb.curveTo(a[0], a[1], b[0], b[1], c[0], c[1]); }
}
