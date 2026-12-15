package kz.foodsave.fileservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.fileservice.application.DocumentStorageService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Скачивание документа по подписанной ссылке. Путь открыт без токена (вкладка
 * браузера его не пошлёт), но без верной HMAC-подписи и в пределах срока
 * ссылки ничего не отдаёт. Ссылку выдаёт только админский
 * GET /api/v1/admin/files/documents/url.
 */
@RestController
@RequestMapping("/api/v1/files/private/documents")
@Tag(name = "Files")
public class PrivateDocumentController {

    private final DocumentStorageService documents;

    public PrivateDocumentController(DocumentStorageService documents) { this.documents = documents; }

    @Operation(summary = "Документ по подписанной ссылке (5 минут)")
    @GetMapping("/{key:.+}")
    public ResponseEntity<InputStreamResource> content(@PathVariable String key,
                                                       @RequestParam("expires") long expires,
                                                       @RequestParam("signature") String signature) {
        if (!documents.verify(key, expires, signature)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return DocumentResponses.stream(documents.open(key));
    }
}
