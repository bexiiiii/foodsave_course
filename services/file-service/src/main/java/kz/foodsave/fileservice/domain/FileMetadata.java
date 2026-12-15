package kz.foodsave.fileservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "file_metadata", schema = "files")
public class FileMetadata {

    @Id
    private UUID id;

    @Column(name = "owner_keycloak_id", nullable = false)
    private UUID ownerKeycloakId;

    @Column(nullable = false, length = 64)
    private String bucket;

    @Column(name = "object_key", nullable = false, length = 512)
    private String objectKey;

    @Column(name = "thumbnail_key", length = 512)
    private String thumbnailKey;

    @Column(name = "original_name", nullable = false, length = 512)
    private String originalName;

    @Column(name = "content_type", nullable = false, length = 128)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "width_px")
    private Integer widthPx;

    @Column(name = "height_px")
    private Integer heightPx;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    protected FileMetadata() {}

    public FileMetadata(UUID id, UUID ownerKeycloakId, String bucket, String objectKey,
                        String thumbnailKey, String originalName, String contentType,
                        long sizeBytes, Integer widthPx, Integer heightPx) {
        this.id = id;
        this.ownerKeycloakId = ownerKeycloakId;
        this.bucket = bucket;
        this.objectKey = objectKey;
        this.thumbnailKey = thumbnailKey;
        this.originalName = originalName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.widthPx = widthPx;
        this.heightPx = heightPx;
    }

    public void markDeleted() { this.deletedAt = OffsetDateTime.now(); }
    public boolean isDeleted() { return deletedAt != null; }

    public UUID getId() { return id; }
    public UUID getOwnerKeycloakId() { return ownerKeycloakId; }
    public String getBucket() { return bucket; }
    public String getObjectKey() { return objectKey; }
    public String getThumbnailKey() { return thumbnailKey; }
    public String getOriginalName() { return originalName; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public Integer getWidthPx() { return widthPx; }
    public Integer getHeightPx() { return heightPx; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public OffsetDateTime getDeletedAt() { return deletedAt; }
}
