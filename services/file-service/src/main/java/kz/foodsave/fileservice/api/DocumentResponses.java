package kz.foodsave.fileservice.api;

import kz.foodsave.fileservice.application.DocumentStorageService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Общий ответ для выдачи закрытого документа: без кэша, без угадывания типа. */
final class DocumentResponses {

    private DocumentResponses() {}

    static ResponseEntity<InputStreamResource> stream(DocumentStorageService.DocumentContent doc) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(doc.contentType()))
                .contentLength(doc.size())
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .header("Referrer-Policy", "no-referrer")
                .header("Content-Disposition", DocumentStorageService.contentDisposition(doc.fileName()))
                .body(new InputStreamResource(doc.stream()));
    }
}
