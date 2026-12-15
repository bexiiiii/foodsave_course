package kz.foodsave.fileservice.application;

import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.http.Method;
import kz.foodsave.fileservice.config.FileProperties;
import kz.foodsave.fileservice.domain.FileMetadata;
import kz.foodsave.fileservice.domain.FileMetadataRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Закрытые документы заведений: договоры и акты. В отличие от картинок файл
 * не перекодируется и лежит в отдельном бакете без публичного доступа.
 * Скачать его можно только по короткоживущей ссылке, которую выдаёт админский API:
 * либо presigned URL самого S3, либо подписанная HMAC ссылка на file-service.
 */
@Service
@Transactional
public class DocumentStorageService {

    private static final Logger log = LoggerFactory.getLogger(DocumentStorageService.class);

    /** Имя объекта, которое кладёт upload: uuid + расширение по сигнатуре файла. */
    static final Pattern DOCUMENT_KEY = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(pdf|jpg|png)$");

    /** Виды документов, определяемые по первым байтам, а не по заголовку клиента. */
    enum DocumentType {
        PDF("application/pdf", "pdf"),
        JPEG("image/jpeg", "jpg"),
        PNG("image/png", "png");

        final String contentType;
        final String extension;

        DocumentType(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }

        static DocumentType byExtension(String ext) {
            for (DocumentType t : values()) {
                if (t.extension.equals(ext)) return t;
            }
            throw new IllegalArgumentException("Unknown extension: " + ext);
        }
    }

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] JPEG_MAGIC = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    private final FileMetadataRepository repo;
    private final MinioClient minio;
    private final FileProperties props;
    private final byte[] signingKey;
    private final Clock clock;

    @Autowired
    public DocumentStorageService(FileMetadataRepository repo, MinioClient minio, FileProperties props) {
        this(repo, minio, props, Clock.systemUTC());
    }

    DocumentStorageService(FileMetadataRepository repo, MinioClient minio, FileProperties props, Clock clock) {
        this.repo = repo;
        this.minio = minio;
        this.props = props;
        this.clock = clock;
        String configured = props.getDocuments().getSigningKey();
        if (configured == null || configured.isBlank()) {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            this.signingKey = random;
            if (!props.getDocuments().isPresignDirect()) {
                log.warn("foodsave.files.documents.signing-key is not set — using a random key; "
                        + "document links break on restart and across replicas");
            }
        } else {
            this.signingKey = configured.getBytes(StandardCharsets.UTF_8);
        }
    }

    public record StoredDocument(String fileKey, String fileName, long size, String contentType) {}

    public record DocumentLink(String url, Instant expiresAt) {}

    public record DocumentContent(InputStream stream, long size, String contentType, String fileName) {}

    /** Определяет тип файла по сигнатуре. null — не PDF, не JPEG и не PNG. */
    static DocumentType sniff(byte[] head) {
        if (startsWith(head, PDF_MAGIC)) return DocumentType.PDF;
        if (startsWith(head, PNG_MAGIC)) return DocumentType.PNG;
        if (startsWith(head, JPEG_MAGIC)) return DocumentType.JPEG;
        return null;
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        if (data.length < prefix.length) return false;
        return Arrays.equals(Arrays.copyOf(data, prefix.length), prefix);
    }

    public StoredDocument upload(UUID ownerKeycloakId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new FoodSaveException("FILE_EMPTY", "Пустой файл");
        }
        long max = props.getDocuments().getMaxBytes();
        if (file.getSize() > max) {
            throw new FoodSaveException("FILE_TOO_LARGE", "Файл больше " + (max / (1024 * 1024)) + " МБ");
        }
        DocumentType type;
        try (InputStream in = file.getInputStream()) {
            type = sniff(in.readNBytes(PNG_MAGIC.length));
        } catch (IOException e) {
            throw new FoodSaveException("UPLOAD_FAILED", "Не удалось прочитать файл");
        }
        if (type == null) {
            throw new FoodSaveException("UNSUPPORTED_TYPE", "Поддерживаются только PDF, JPEG и PNG");
        }
        // Заголовок клиента сверяем с содержимым: PDF, присланный как картинка, — подозрителен.
        String declared = file.getContentType();
        if (declared != null && !declared.isBlank()
                && !"application/octet-stream".equalsIgnoreCase(declared)
                && !type.contentType.equalsIgnoreCase(declared)
                && !(type == DocumentType.JPEG && "image/jpg".equalsIgnoreCase(declared))) {
            throw new FoodSaveException("UNSUPPORTED_TYPE", "Содержимое файла не совпадает с типом " + declared);
        }

        UUID id = UUID.randomUUID();
        String key = id + "." + type.extension;
        String bucket = bucketName();
        try (InputStream in = file.getInputStream()) {
            minio.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(in, file.getSize(), -1)
                    .contentType(type.contentType)
                    .build());
        } catch (Exception e) {
            throw new FoodSaveException("STORAGE_WRITE_FAILED", e.getMessage());
        }
        String name = safeName(file.getOriginalFilename());
        repo.save(new FileMetadata(id, ownerKeycloakId, bucket, key, null, name, type.contentType,
                file.getSize(), null, null));
        return new StoredDocument(key, name, file.getSize(), type.contentType);
    }

    /** Короткоживущая ссылка на скачивание. */
    @Transactional(readOnly = true)
    public DocumentLink link(String key) {
        FileMetadata meta = metadata(key);
        long ttl = props.getDocuments().getLinkTtlSeconds();
        Instant expiresAt = clock.instant().plusSeconds(ttl);
        if (props.getDocuments().isPresignDirect()) {
            try {
                String url = minio.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                        .method(Method.GET)
                        .bucket(bucketName())
                        .object(key)
                        .expiry((int) ttl, TimeUnit.SECONDS)
                        .extraQueryParams(Map.of(
                                "response-content-disposition", contentDisposition(meta.getOriginalName()),
                                "response-content-type", meta.getContentType()))
                        .build());
                return new DocumentLink(url, expiresAt);
            } catch (Exception e) {
                throw new FoodSaveException("STORAGE_ERROR", "Не удалось подготовить ссылку: " + e.getMessage());
            }
        }
        long exp = expiresAt.getEpochSecond();
        String base = props.getDocuments().getDownloadBaseUrl();
        base = base == null ? "" : base.replaceAll("/+$", "");
        String url = base + "/api/v1/files/private/documents/" + key
                + "?expires=" + exp + "&signature=" + sign(key, exp);
        return new DocumentLink(url, expiresAt);
    }

    /** Проверка подписанной ссылки: подпись верна и срок не вышел. */
    public boolean verify(String key, long expires, String signature) {
        if (key == null || signature == null || !DOCUMENT_KEY.matcher(key).matches()) return false;
        if (clock.instant().getEpochSecond() > expires) return false;
        byte[] expected = sign(key, expires).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, signature.getBytes(StandardCharsets.US_ASCII));
    }

    /** Поток файла из закрытого бакета. Вызывающий закрывает stream. */
    @Transactional(readOnly = true)
    public DocumentContent open(String key) {
        FileMetadata meta = metadata(key);
        try {
            GetObjectResponse response = minio.getObject(
                    GetObjectArgs.builder().bucket(bucketName()).object(key).build());
            // Тип — из белого списка по расширению ключа, а не из метаданных объекта.
            DocumentType type = DocumentType.byExtension(key.substring(key.lastIndexOf('.') + 1));
            return new DocumentContent(response, meta.getSizeBytes(), type.contentType, meta.getOriginalName());
        } catch (io.minio.errors.ErrorResponseException e) {
            throw new NotFoundException("Document", key);
        } catch (Exception e) {
            throw new FoodSaveException("STORAGE_ERROR", "Не удалось прочитать файл: " + e.getMessage());
        }
    }

    public String bucketName() {
        return props.getMinio().getBucketPrefix() + props.getDocuments().getBucket();
    }

    private FileMetadata metadata(String key) {
        if (key == null || !DOCUMENT_KEY.matcher(key).matches()) {
            throw new FoodSaveException("BAD_REQUEST", "Недопустимый ключ документа");
        }
        return repo.findByBucketAndObjectKey(bucketName(), key)
                .filter(m -> !m.isDeleted())
                .orElseThrow(() -> new NotFoundException("Document", key));
    }

    String sign(String key, long expires) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(signingKey, "HmacSHA256"));
            byte[] sig = mac.doFinal((key + "\n" + expires).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    /** inline + имя файла в RFC 5987, чтобы кириллица не ломала заголовок. */
    public static String contentDisposition(String fileName) {
        String name = fileName == null || fileName.isBlank() ? "document" : fileName;
        String ascii = name.replaceAll("[^A-Za-z0-9._ -]", "_");
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
        return "inline; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }

    private static String safeName(String name) {
        if (name == null || name.isBlank()) return "document";
        // Путь из Windows-браузеров и управляющие символы — прочь.
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"]", "_").trim();
        if (base.isEmpty()) return "document";
        return base.length() > 255 ? base.substring(0, 255) : base;
    }
}
