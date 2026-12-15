package kz.foodsave.shared.export;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.List;

/**
 * Единая точка экспорта таблиц в CSV/PDF.
 * Контроллеры строят {@link Tabular} и зовут {@link #respond}.
 */
public final class Exports {

    private Exports() {}

    public record Tabular(String title, String filename, List<String> header, List<List<String>> rows) {}

    public enum Format { CSV, PDF }

    public static Format parse(String fmt) {
        return (fmt != null && fmt.equalsIgnoreCase("pdf")) ? Format.PDF : Format.CSV;
    }

    public static ResponseEntity<byte[]> respond(Format format, Tabular t) {
        byte[] body;
        MediaType type;
        String ext;
        if (format == Format.PDF) {
            body = PdfTableRenderer.toBytes(t.title(), t.header(), t.rows());
            type = MediaType.APPLICATION_PDF;
            ext = "pdf";
        } else {
            body = CsvWriter.toBytes(t.header(), t.rows());
            type = new MediaType("text", "csv");
            ext = "csv";
        }
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(type);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(t.filename() + "." + ext).build());
        return ResponseEntity.ok().headers(headers).body(body);
    }
}
