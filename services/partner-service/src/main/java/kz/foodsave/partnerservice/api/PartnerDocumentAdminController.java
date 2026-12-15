package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.partnerservice.api.dto.PartnerDtos;
import kz.foodsave.partnerservice.application.PartnerDocumentService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/partners/{partnerId}/documents")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Partner documents (Admin)")
public class PartnerDocumentAdminController {

    /** «Сегодня» для просрочки — по времени Казахстана, а не UTC сервера. */
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");

    private final PartnerDocumentService documents;

    public PartnerDocumentAdminController(PartnerDocumentService documents) {
        this.documents = documents;
    }

    @Operation(summary = "Документы заведения",
            description = "Договоры, акты и прочее, новые сверху. expired = срок действия (validUntil) прошёл. "
                    + "Постоянной ссылки нет: скачивание — GET /api/v1/admin/files/documents/url?key={fileKey} (5 минут). "
                    + "legacyPublic = true — старый документ в публичном бакете (downloadUrl заполнен), его стоит перезагрузить.")
    @GetMapping
    public ResponseEntity<List<PartnerDtos.DocumentResponse>> list(@PathVariable UUID partnerId) {
        LocalDate today = LocalDate.now(KZ);
        return ResponseEntity.ok(documents.list(partnerId).stream()
                .map(d -> PartnerDtos.DocumentResponse.from(d, today)).toList());
    }

    @Operation(summary = "Добавить документ",
            description = "Сначала файл загружается в закрытое хранилище POST /api/v1/admin/files/documents, "
                    + "потом сюда приходят его fileKey, fileName, contentType, size, вид (CONTRACT, ACT, OTHER) и даты. "
                    + "Постоянная ссылка не хранится; fileUrl в запросе игнорируется. "
                    + "Пишется в журнал заведения как PARTNER_DOCUMENT_ADD.")
    @PostMapping
    public ResponseEntity<PartnerDtos.DocumentResponse> add(
            @PathVariable UUID partnerId, @Valid @RequestBody PartnerDtos.DocumentCreateRequest req) {
        return ResponseEntity.ok(PartnerDtos.DocumentResponse.from(documents.add(partnerId, req), LocalDate.now(KZ)));
    }

    @Operation(summary = "Удалить документ",
            description = "Удаляет запись о документе (файл в file-service остаётся). "
                    + "Пишется в журнал как PARTNER_DOCUMENT_DELETE.")
    @DeleteMapping("/{documentId}")
    public ResponseEntity<Void> delete(@PathVariable UUID partnerId, @PathVariable UUID documentId) {
        documents.delete(partnerId, documentId);
        return ResponseEntity.noContent().build();
    }
}
