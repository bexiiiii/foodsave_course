package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.api.dto.PartnerDtos;
import kz.foodsave.partnerservice.domain.PartnerDocument;
import kz.foodsave.partnerservice.domain.PartnerDocumentRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Договоры и акты заведения. Файл загружается заранее в закрытое хранилище
 * file-service (POST /api/v1/admin/files/documents), здесь он только
 * регистрируется: ключ файла, тип, размер, сроки действия. Постоянной ссылки
 * не храним — скачивание идёт по ссылке на 5 минут из file-service.
 * Каждое добавление и удаление пишется в журнал заведения.
 */
@Service
@Transactional
public class PartnerDocumentService {

    /** Ключ из закрытого хранилища file-service: uuid + расширение. */
    private static final Pattern PRIVATE_KEY =
            Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(pdf|jpg|png)$");

    private static final Map<String, String> TYPE_BY_EXTENSION =
            Map.of("pdf", "application/pdf", "jpg", "image/jpeg", "png", "image/png");

    private static final Set<String> ALLOWED_TYPES = Set.copyOf(TYPE_BY_EXTENSION.values());

    private final PartnerDocumentRepository documents;
    private final PartnerService partners;

    public PartnerDocumentService(PartnerDocumentRepository documents, PartnerService partners) {
        this.documents = documents;
        this.partners = partners;
    }

    @Transactional(readOnly = true)
    public List<PartnerDocument> list(UUID partnerId) {
        partners.byId(partnerId);
        return documents.findByPartnerIdOrderByCreatedAtDesc(partnerId);
    }

    public PartnerDocument add(UUID partnerId, PartnerDtos.DocumentCreateRequest req) {
        partners.byId(partnerId);
        String key = req.fileKey().trim().toLowerCase(Locale.ROOT);
        // Принимаем только файлы из закрытого хранилища. Ключ картинки из публичного
        // бакета (uuid без расширения) — это и есть утечка договора по ссылке.
        if (!PRIVATE_KEY.matcher(key).matches()) {
            throw new FoodSaveException("BAD_REQUEST",
                    "fileKey должен быть ключом из POST /api/v1/admin/files/documents (закрытое хранилище)");
        }
        if (req.signedAt() != null && req.validUntil() != null && req.validUntil().isBefore(req.signedAt())) {
            throw new FoodSaveException("BAD_REQUEST", "Срок действия не может закончиться раньше даты подписания");
        }
        // Тип надёжнее брать из ключа: его расширение file-service ставит по сигнатуре файла.
        String typeFromKey = TYPE_BY_EXTENSION.get(key.substring(key.lastIndexOf('.') + 1));
        String contentType = req.contentType() == null ? null : req.contentType().trim().toLowerCase(Locale.ROOT);
        if (contentType == null || !ALLOWED_TYPES.contains(contentType) || !contentType.equals(typeFromKey)) {
            contentType = typeFromKey;
        }
        UUID actor = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        // fileUrl из запроса не сохраняем: постоянной ссылки на закрытый файл быть не должно.
        PartnerDocument doc = documents.save(new PartnerDocument(partnerId, req.kind(), key,
                req.fileName().trim(), contentType, req.size(), req.signedAt(), req.validUntil(), actor));
        partners.recordEvent("PARTNER_DOCUMENT_ADD", partnerId, null, snapshot(doc));
        return doc;
    }

    public void delete(UUID partnerId, UUID documentId) {
        PartnerDocument doc = documents.findByIdAndPartnerId(documentId, partnerId)
                .orElseThrow(() -> new NotFoundException("PartnerDocument", documentId.toString()));
        documents.delete(doc);
        partners.recordEvent("PARTNER_DOCUMENT_DELETE", partnerId, snapshot(doc), null);
    }

    private static Map<String, Object> snapshot(PartnerDocument d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("documentId", d.getId());
        m.put("kind", d.getKind().name());
        m.put("fileName", d.getFileName());
        m.put("fileKey", d.getFileKey());
        m.put("legacyPublic", d.isLegacyPublic());
        m.put("signedAt", d.getSignedAt() == null ? null : d.getSignedAt().toString());
        m.put("validUntil", d.getValidUntil() == null ? null : d.getValidUntil().toString());
        return m;
    }
}
