package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Документ заведения: договор, акт или что-то ещё. Файл хранит file-service
 * в закрытом бакете partner-documents, здесь — его ключ, тип, размер и сроки.
 * Загружает администратор. Старые записи (до закрытого хранилища) хранят
 * ещё и постоянную ссылку file_url на публичный бакет — это «legacy public».
 */
@Entity
@Table(name = "partner_documents")
public class PartnerDocument {

    public enum Kind { CONTRACT, ACT, OTHER }

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Kind kind;

    @Column(name = "file_key", nullable = false, length = 255)
    private String fileKey;

    /** Только у старых записей: публичная ссылка. Новые пишутся без неё. */
    @Column(name = "file_url", length = 1000)
    private String fileUrl;

    @Column(name = "content_type", length = 128)
    private String contentType;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "signed_at")
    private LocalDate signedAt;

    @Column(name = "valid_until")
    private LocalDate validUntil;

    @Column(name = "uploaded_by")
    private UUID uploadedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PartnerDocument() {}

    public PartnerDocument(UUID partnerId, Kind kind, String fileKey, String fileUrl, String fileName,
                           LocalDate signedAt, LocalDate validUntil, UUID uploadedBy) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.kind = kind;
        this.fileKey = fileKey;
        this.fileUrl = fileUrl;
        this.fileName = fileName;
        this.signedAt = signedAt;
        this.validUntil = validUntil;
        this.uploadedBy = uploadedBy;
        this.createdAt = Instant.now();
    }

    /** Новый документ в закрытом хранилище: только ключ файла, без постоянной ссылки. */
    public PartnerDocument(UUID partnerId, Kind kind, String fileKey, String fileName, String contentType,
                           Long sizeBytes, LocalDate signedAt, LocalDate validUntil, UUID uploadedBy) {
        this(partnerId, kind, fileKey, null, fileName, signedAt, validUntil, uploadedBy);
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
    }

    /** Старая запись с публичной ссылкой — файл лежит в открытом бакете. */
    public boolean isLegacyPublic() {
        return fileUrl != null && !fileUrl.isBlank();
    }

    /** Срок действия прошёл: valid_until раньше сегодняшнего дня. */
    public boolean isExpired(LocalDate today) {
        return validUntil != null && validUntil.isBefore(today);
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public Kind getKind() { return kind; }
    public String getFileKey() { return fileKey; }
    public String getFileUrl() { return fileUrl; }
    public String getFileName() { return fileName; }
    public String getContentType() { return contentType; }
    public Long getSizeBytes() { return sizeBytes; }
    public LocalDate getSignedAt() { return signedAt; }
    public LocalDate getValidUntil() { return validUntil; }
    public UUID getUploadedBy() { return uploadedBy; }
    public Instant getCreatedAt() { return createdAt; }
}
