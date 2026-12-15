package kz.foodsave.fileservice.application;

import kz.foodsave.fileservice.config.FileProperties;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentStorageServiceTest {

    private static final String KEY = "0f8fad5b-d9cb-469f-a165-70867728950e.pdf";
    private static final Instant NOW = Instant.parse("2026-10-29T10:00:00Z");

    private static DocumentStorageService service(Instant now) {
        FileProperties props = new FileProperties();
        props.getDocuments().setSigningKey("test-secret");
        return new DocumentStorageService(null, null, props, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void sniffRecognisesPdfJpegPng() {
        assertThat(DocumentStorageService.sniff("%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII)))
                .isEqualTo(DocumentStorageService.DocumentType.PDF);
        assertThat(DocumentStorageService.sniff(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}))
                .isEqualTo(DocumentStorageService.DocumentType.JPEG);
        assertThat(DocumentStorageService.sniff(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}))
                .isEqualTo(DocumentStorageService.DocumentType.PNG);
    }

    @Test
    void sniffRejectsOtherContent() {
        assertThat(DocumentStorageService.sniff("<html><script>".getBytes(StandardCharsets.US_ASCII))).isNull();
        assertThat(DocumentStorageService.sniff(new byte[]{'P', 'K', 3, 4})).isNull();   // docx/zip
        assertThat(DocumentStorageService.sniff(new byte[0])).isNull();
    }

    @Test
    void signedLinkVerifiesWithinTtl() {
        DocumentStorageService s = service(NOW);
        long exp = NOW.plusSeconds(300).getEpochSecond();
        assertThat(s.verify(KEY, exp, s.sign(KEY, exp))).isTrue();
    }

    @Test
    void expiredLinkIsRejected() {
        long exp = NOW.plusSeconds(300).getEpochSecond();
        String sig = service(NOW).sign(KEY, exp);
        assertThat(service(NOW.plusSeconds(301)).verify(KEY, exp, sig)).isFalse();
    }

    @Test
    void tamperedLinkIsRejected() {
        DocumentStorageService s = service(NOW);
        long exp = NOW.plusSeconds(300).getEpochSecond();
        String sig = s.sign(KEY, exp);
        assertThat(s.verify(KEY, exp + 3600, sig)).isFalse();
        assertThat(s.verify("1f8fad5b-d9cb-469f-a165-70867728950e.pdf", exp, sig)).isFalse();
        assertThat(s.verify("../partner-images/x.webp", exp, sig)).isFalse();
    }

    @Test
    void contentDispositionKeepsCyrillicName() {
        assertThat(DocumentStorageService.contentDisposition("Договор.pdf"))
                .startsWith("inline; filename=\"")
                .contains("filename*=UTF-8''%D0%94");
    }
}
