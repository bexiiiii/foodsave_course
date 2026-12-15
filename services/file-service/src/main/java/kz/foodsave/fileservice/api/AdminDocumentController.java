package kz.foodsave.fileservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.fileservice.api.dto.FileDtos;
import kz.foodsave.fileservice.application.DocumentStorageService;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

/**
 * Документы заведений (договоры, акты) в закрытом бакете. Только для админов:
 * загрузка как есть (PDF/JPEG/PNG до 20 МБ) и выдача ссылки на 5 минут.
 */
@RestController
@RequestMapping("/api/v1/admin/files/documents")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Partner documents storage (Admin)")
public class AdminDocumentController {

    private final DocumentStorageService documents;

    public AdminDocumentController(DocumentStorageService documents) { this.documents = documents; }

    @Operation(summary = "Загрузить документ в закрытое хранилище",
            description = "multipart, поле file. PDF, JPEG или PNG до 20 МБ; тип проверяется по сигнатуре, "
                    + "файл не перекодируется. Ответ: fileKey, fileName, size, contentType — "
                    + "fileKey передаётся в POST /api/v1/admin/partners/{id}/documents.")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FileDtos.DocumentUploadResponse> upload(@RequestParam("file") MultipartFile file) {
        DocumentStorageService.StoredDocument d = documents.upload(currentKeycloakId(), file);
        return ResponseEntity.ok(new FileDtos.DocumentUploadResponse(d.fileKey(), d.fileName(), d.size(), d.contentType()));
    }

    @Operation(summary = "Ссылка на скачивание документа",
            description = "Действует 5 минут. Либо presigned URL S3, либо подписанная ссылка на "
                    + "GET /api/v1/files/private/documents/{key} (может быть относительной — "
                    + "тогда клиент добавляет адрес API).")
    @GetMapping("/url")
    public ResponseEntity<FileDtos.DocumentLinkResponse> url(@RequestParam("key") String key) {
        DocumentStorageService.DocumentLink link = documents.link(key);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new FileDtos.DocumentLinkResponse(link.url(), link.expiresAt()));
    }

    @Operation(summary = "Скачать документ под админским токеном (поток)")
    @GetMapping("/{key:.+}")
    public ResponseEntity<InputStreamResource> content(@PathVariable String key) {
        return DocumentResponses.stream(documents.open(key));
    }

    private static UUID currentKeycloakId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
    }
}
