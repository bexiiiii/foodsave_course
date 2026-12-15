package kz.foodsave.fileservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "foodsave.files")
public class FileProperties {

    private Minio minio = new Minio();
    private Documents documents = new Documents();
    private long maxBytes = 50L * 1024 * 1024;
    private List<String> allowedContentTypes = List.of("image/jpeg", "image/png", "image/webp", "video/mp4");
    private int thumbnailSize = 400;
    private List<String> buckets = List.of("partner-images", "box-images", "user-avatars", "ad-banners", "support", "reviews", "ugc-videos");

    public Minio getMinio() { return minio; }
    public Documents getDocuments() { return documents; }
    public void setDocuments(Documents documents) { this.documents = documents; }
    public void setMinio(Minio minio) { this.minio = minio; }
    public long getMaxBytes() { return maxBytes; }
    public void setMaxBytes(long maxBytes) { this.maxBytes = maxBytes; }
    public List<String> getAllowedContentTypes() { return allowedContentTypes; }
    public void setAllowedContentTypes(List<String> allowedContentTypes) { this.allowedContentTypes = allowedContentTypes; }
    public int getThumbnailSize() { return thumbnailSize; }
    public void setThumbnailSize(int thumbnailSize) { this.thumbnailSize = thumbnailSize; }
    public List<String> getBuckets() { return buckets; }
    public void setBuckets(List<String> buckets) { this.buckets = buckets; }

    public static class Minio {
        private String endpoint = "http://localhost:9000";
        private String accessKey = "minioadmin";
        private String secretKey = "minioadmin";
        private String publicBaseUrl = "http://localhost:9000";
        /** Регион S3. MinIO local — пусто; Yandex Object Storage — ru-central1. */
        private String region = "";
        /** Создавать бакеты при старте. true для MinIO local; false для Yandex (бакеты создаются в консоли). */
        private boolean autoCreateBuckets = true;
        /** Префикс к именам бакетов — у Yandex имена глобально уникальны (напр. "foodsave-prod-"). */
        private String bucketPrefix = "";

        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
        public String getAccessKey() { return accessKey; }
        public void setAccessKey(String accessKey) { this.accessKey = accessKey; }
        public String getSecretKey() { return secretKey; }
        public void setSecretKey(String secretKey) { this.secretKey = secretKey; }
        public String getPublicBaseUrl() { return publicBaseUrl; }
        public void setPublicBaseUrl(String publicBaseUrl) { this.publicBaseUrl = publicBaseUrl; }
        public String getRegion() { return region; }
        public void setRegion(String region) { this.region = region; }
        public boolean isAutoCreateBuckets() { return autoCreateBuckets; }
        public void setAutoCreateBuckets(boolean v) { this.autoCreateBuckets = v; }
        public String getBucketPrefix() { return bucketPrefix; }
        public void setBucketPrefix(String bucketPrefix) { this.bucketPrefix = bucketPrefix; }
    }

    /**
     * Закрытое хранилище документов заведений (договоры, акты). Отдельный бакет
     * без публичного доступа: в список {@link #buckets} его включать нельзя —
     * сервис откажется стартовать. Файлы хранятся как есть, без перекодирования.
     */
    public static class Documents {
        /** Логическое имя бакета (к нему добавляется minio.bucket-prefix). */
        private String bucket = "partner-documents";
        /** Предел размера документа: 20 МБ. */
        private long maxBytes = 20L * 1024 * 1024;
        /** Сколько живёт ссылка на скачивание, секунд (5 минут). */
        private long linkTtlSeconds = 300;
        /**
         * true — отдавать presigned URL самого S3 (Yandex Object Storage: endpoint
         * доступен из браузера). false — подписанную ссылку на file-service, который
         * сам читает файл из хранилища (MinIO во внутренней сети).
         */
        private boolean presignDirect = false;
        /**
         * Секрет HMAC для подписанных ссылок file-service. Пусто — генерируется при
         * старте (ссылки перестают работать после рестарта; при нескольких репликах
         * задайте общий секрет).
         */
        private String signingKey = "";
        /**
         * Внешний адрес API для подписанных ссылок (напр. https://api.dev.foodsave.kz).
         * Пусто — ссылка относительная (/api/v1/files/private/...), клиент добавляет свой API base.
         */
        private String downloadBaseUrl = "";

        public String getBucket() { return bucket; }
        public void setBucket(String bucket) { this.bucket = bucket; }
        public long getMaxBytes() { return maxBytes; }
        public void setMaxBytes(long maxBytes) { this.maxBytes = maxBytes; }
        public long getLinkTtlSeconds() { return linkTtlSeconds; }
        public void setLinkTtlSeconds(long linkTtlSeconds) { this.linkTtlSeconds = linkTtlSeconds; }
        public boolean isPresignDirect() { return presignDirect; }
        public void setPresignDirect(boolean presignDirect) { this.presignDirect = presignDirect; }
        public String getSigningKey() { return signingKey; }
        public void setSigningKey(String signingKey) { this.signingKey = signingKey; }
        public String getDownloadBaseUrl() { return downloadBaseUrl; }
        public void setDownloadBaseUrl(String downloadBaseUrl) { this.downloadBaseUrl = downloadBaseUrl; }
    }
}
