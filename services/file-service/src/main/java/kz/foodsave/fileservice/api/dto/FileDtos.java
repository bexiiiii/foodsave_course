package kz.foodsave.fileservice.api.dto;

import kz.foodsave.fileservice.domain.FileMetadata;

import java.time.OffsetDateTime;
import java.util.UUID;

public class FileDtos {

    public record FileResponse(
            UUID id,
            String bucket,
            String url,
            String thumbnailUrl,
            String contentType,
            long sizeBytes,
            Integer widthPx,
            Integer heightPx,
            OffsetDateTime createdAt
    ) {
        public static FileResponse from(FileMetadata m, String publicBaseUrl) {
            String url = publicBaseUrl + "/" + m.getBucket() + "/" + m.getObjectKey();
            String thumb = m.getThumbnailKey() == null ? null
                    : publicBaseUrl + "/" + m.getBucket() + "/" + m.getThumbnailKey();
            return new FileResponse(m.getId(), m.getBucket(), url, thumb, m.getContentType(),
                    m.getSizeBytes(), m.getWidthPx(), m.getHeightPx(), m.getCreatedAt());
        }
    }

    /** Ответ загрузки документа в закрытое хранилище. URL не отдаём — только ключ. */
    public record DocumentUploadResponse(String fileKey, String fileName, long size, String contentType) {}

    /** Короткоживущая ссылка на скачивание документа. */
    public record DocumentLinkResponse(String url, java.time.Instant expiresAt) {}
}
