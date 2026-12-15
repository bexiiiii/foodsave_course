package kz.foodsave.fileservice.application;

import io.minio.GetObjectArgs;
import io.minio.GetObjectResponse;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import kz.foodsave.fileservice.config.FileProperties;
import kz.foodsave.fileservice.domain.Bucket;
import kz.foodsave.fileservice.domain.FileMetadata;
import kz.foodsave.fileservice.domain.FileMetadataRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import net.coobird.thumbnailator.Thumbnails;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.UUID;

@Service
@Transactional
public class FileService {

    /** UUID-имя объекта, которое кладёт upload: 32 hex + дефисы, опционально -thumb, .webp */
    /** Что вообще разрешено отдавать по публичной ссылке. */
    private static final java.util.Set<String> SERVABLE_TYPES =
            java.util.Set.of("image/webp", "image/jpeg", "image/png", "video/mp4");

    private static final java.util.regex.Pattern OBJECT_KEY =
            java.util.regex.Pattern.compile("^[0-9a-fA-F-]{36}(-thumb)?\\.webp$");

    /**
     * JPEG-копия той же картинки: {@code <uuid>.jpg}. Нужна превью ссылок —
     * WhatsApp и часть мессенджеров не показывают og:image в WebP, и ссылка
     * на бокс уходила без фото.
     */
    private static final java.util.regex.Pattern JPEG_KEY =
            java.util.regex.Pattern.compile("^([0-9a-fA-F-]{36})\\.jpg$");

    private static final java.util.regex.Pattern VIDEO_KEY =
            java.util.regex.Pattern.compile("^[0-9a-fA-F-]{36}\\.mp4$");

    /** Сторона превью: 1200 px — размер, под который мессенджеры режут og:image. */
    private static final int PREVIEW_MAX_SIDE = 1200;

    private final FileMetadataRepository repo;
    private final MinioClient minio;
    private final FileProperties props;

    public FileService(FileMetadataRepository repo, MinioClient minio, FileProperties props) {
        this.repo = repo;
        this.minio = minio;
        this.props = props;
    }

    /** Больше этого декодируем с прореживанием: 12 Мп = ~48 МБ в памяти. */
    static final long TARGET_PIXELS = 12_000_000L;
    /** Больше не принимаем: 60 Мп (с запасом над 48-Мп фото) и сторона до 16384 — даже полное декодирование влезает в heap. */
    static final long MAX_SOURCE_PIXELS = 60_000_000L;
    static final int MAX_SIDE = 16_384;

    /**
     * ImageIO.read раскрывал картинку целиком: PNG на 10 МБ размером 30000×30000
     * занимал гигабайты heap и ронял сервис. Размер читаем из заголовка, а большие
     * фото (телефоны снимают до 48 Мп) декодируем с прореживанием — не отказываем.
     */
    static BufferedImage decodeBounded(byte[] bytes, String contentType) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = in == null ? java.util.Collections.emptyIterator() : ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                // Декодируем только JPEG/PNG (штатные построчные декодеры JDK) или WebP, если он
                // и объявлен как WebP. Клиенты нередко ставят тип по расширению, поэтому JPEG↔PNG
                // не отбиваем; любой другой распознанный формат — отказ.
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                boolean webp = format.contains("webp");
                boolean jdkRaster = format.equals("jpeg") || format.equals("jpg") || format.equals("png");
                if (!jdkRaster && !(webp && "image/webp".equals(contentType))) {
                    throw new FoodSaveException("UNSUPPORTED_TYPE", "File content does not match " + contentType);
                }
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                long pixels = (long) width * height;
                // Прореживание у WebP-декодера не гарантировано (может раскрыть картинку целиком) —
                // для него предел ниже, для JPEG/PNG оно построчное.
                long limit = webp ? TARGET_PIXELS : MAX_SOURCE_PIXELS;
                if (width > MAX_SIDE || height > MAX_SIDE || pixels > limit) {
                    throw new FoodSaveException("IMAGE_TOO_LARGE", "Image dimensions are too large");
                }
                ImageReadParam param = reader.getDefaultReadParam();
                if (pixels > TARGET_PIXELS) {
                    int step = (int) Math.ceil(Math.sqrt((double) pixels / TARGET_PIXELS));
                    param.setSourceSubsampling(step, step, 0, 0);
                }
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }

    public FileMetadata upload(UUID ownerKeycloakId, Bucket bucket, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new FoodSaveException("FILE_EMPTY", "Empty upload");
        }
        if (file.getSize() > props.getMaxBytes()) {
            throw new FoodSaveException("FILE_TOO_LARGE",
                    "File exceeds max size: " + props.getMaxBytes() + " bytes");
        }
        String contentType = file.getContentType();
        if (contentType == null || !props.getAllowedContentTypes().contains(contentType)) {
            throw new FoodSaveException("UNSUPPORTED_TYPE",
                    "Unsupported content type: " + contentType);
        }

        if ("video/mp4".equals(contentType)) {
            if (bucket != Bucket.UGC_VIDEOS) {
                throw new FoodSaveException("UNSUPPORTED_TYPE", "Video uploads are allowed only for ugc-videos");
            }
            return uploadVideo(ownerKeycloakId, bucket, file);
        }

        try {
            BufferedImage source = decodeBounded(file.getBytes(), contentType);
            if (source == null) {
                throw new FoodSaveException("INVALID_IMAGE", "Cannot decode image");
            }

            byte[] webp = encodeWebp(source);
            byte[] thumb = encodeWebp(Thumbnails.of(source)
                    .size(props.getThumbnailSize(), props.getThumbnailSize())
                    .asBufferedImage());

            UUID id = UUID.randomUUID();
            String objectKey = id + ".webp";
            String thumbKey = id + "-thumb.webp";

            String bucketName = props.getMinio().getBucketPrefix() + bucket.value();
            putObject(bucketName, objectKey, webp, "image/webp");
            putObject(bucketName, thumbKey, thumb, "image/webp");

            FileMetadata meta = new FileMetadata(
                    id, ownerKeycloakId, bucketName, objectKey, thumbKey,
                    safeOriginalName(file.getOriginalFilename()), "image/webp",
                    webp.length, source.getWidth(), source.getHeight()
            );
            return repo.save(meta);
        } catch (IOException e) {
            throw new FoodSaveException("IMAGE_PROCESSING_FAILED", e.getMessage());
        }
    }

    private FileMetadata uploadVideo(UUID ownerKeycloakId, Bucket bucket, MultipartFile file) {
        try {
            UUID id = UUID.randomUUID();
            String objectKey = id + ".mp4";
            String bucketName = props.getMinio().getBucketPrefix() + bucket.value();
            byte[] bytes = file.getBytes();
            putObject(bucketName, objectKey, bytes, "video/mp4");
            return repo.save(new FileMetadata(id, ownerKeycloakId, bucketName, objectKey, null,
                    safeOriginalName(file.getOriginalFilename()), "video/mp4", bytes.length, null, null));
        } catch (IOException e) {
            throw new FoodSaveException("VIDEO_PROCESSING_FAILED", e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public FileMetadata get(UUID id) {
        FileMetadata m = repo.findById(id)
                .orElseThrow(() -> new NotFoundException("File", id.toString()));
        // Документы заведений лежат в закрытом бакете: через публичные /files/{id}
        // их не показываем и не удаляем — только через админский API документов.
        String documentsBucket = props.getMinio().getBucketPrefix() + props.getDocuments().getBucket();
        if (m.isDeleted() || documentsBucket.equals(m.getBucket())) {
            throw new NotFoundException("File", id.toString());
        }
        return m;
    }

    public void delete(UUID id, UUID requesterKeycloakId) {
        FileMetadata m = get(id);
        if (!m.getOwnerKeycloakId().equals(requesterKeycloakId)) {
            throw new FoodSaveException("FORBIDDEN", "Only the owner can delete this file");
        }
        try {
            minio.removeObject(RemoveObjectArgs.builder()
                    .bucket(m.getBucket()).object(m.getObjectKey()).build());
            if (m.getThumbnailKey() != null) {
                minio.removeObject(RemoveObjectArgs.builder()
                        .bucket(m.getBucket()).object(m.getThumbnailKey()).build());
            }
        } catch (Exception e) {
            throw new FoodSaveException("STORAGE_DELETE_FAILED", e.getMessage());
        }
        m.markDeleted();
    }

    /**
     * Отдаёт сам файл. Раньше наружу торчали только метаданные, а publicBaseUrl
     * вёл в никуда — то есть загруженные картинки нельзя было показать.
     *
     * <p>Имя объекта приходит из URL, поэтому bucket проверяется по enum, а ключ —
     * по строгому шаблону: иначе через {@code ../} можно было бы дотянуться
     * до чужого бакета.</p>
     */
    public ObjectContent download(String bucketValue, String objectKey) {
        Bucket bucket = Bucket.fromValue(bucketValue);
        java.util.regex.Matcher jpeg = JPEG_KEY.matcher(objectKey);
        if (jpeg.matches()) {
            return jpegPreview(bucket, jpeg.group(1));
        }
        if (!OBJECT_KEY.matcher(objectKey).matches() && !VIDEO_KEY.matcher(objectKey).matches()) {
            throw new FoodSaveException("BAD_REQUEST", "Недопустимое имя объекта");
        }
        String bucketName = props.getMinio().getBucketPrefix() + bucket.value();
        try {
            GetObjectResponse response = minio.getObject(
                    GetObjectArgs.builder().bucket(bucketName).object(objectKey).build());
            byte[] bytes = response.readAllBytes();
            // Тип берём из белого списка, а не из метаданных объекта: иначе тот,
            // кто сумеет положить объект с text/html, получит XSS на нашем домене.
            String stored = response.headers().get("Content-Type");
            String contentType = SERVABLE_TYPES.contains(stored) ? stored : "application/octet-stream";
            return new ObjectContent(bytes, contentType);
        } catch (io.minio.errors.ErrorResponseException e) {
            throw new NotFoundException("File", objectKey);
        } catch (Exception e) {
            throw new FoodSaveException("STORAGE_ERROR", "Не удалось прочитать файл: " + e.getMessage());
        }
    }

    /**
     * JPEG из исходного WebP. Первый запрос перекодирует и кладёт результат
     * рядом, следующие отдают готовый файл — мессенджеры приходят за
     * превью пачкой, перекодировать каждый раз незачем.
     */
    private ObjectContent jpegPreview(Bucket bucket, String id) {
        String bucketName = props.getMinio().getBucketPrefix() + bucket.value();
        String jpegKey = id + ".jpg";
        try (GetObjectResponse cached = minio.getObject(
                GetObjectArgs.builder().bucket(bucketName).object(jpegKey).build())) {
            return new ObjectContent(cached.readAllBytes(), "image/jpeg");
        } catch (io.minio.errors.ErrorResponseException e) {
            // ещё не перекодировали — ниже
        } catch (Exception e) {
            throw new FoodSaveException("STORAGE_ERROR", "Не удалось прочитать файл: " + e.getMessage());
        }
        byte[] source = download(bucket.value(), id + ".webp").bytes();
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(source));
            if (image == null) throw new NotFoundException("File", jpegKey);
            // У JPEG нет альфа-канала: прозрачный фон иначе станет чёрным.
            BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D g = rgb.createGraphics();
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
            g.drawImage(image, 0, 0, null);
            g.dispose();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            var builder = Thumbnails.of(rgb).outputFormat("jpg").outputQuality(0.85);
            if (Math.max(rgb.getWidth(), rgb.getHeight()) > PREVIEW_MAX_SIDE) {
                builder.size(PREVIEW_MAX_SIDE, PREVIEW_MAX_SIDE);
            } else {
                builder.scale(1.0);
            }
            builder.toOutputStream(out);
            byte[] bytes = out.toByteArray();
            try {
                putObject(bucketName, jpegKey, bytes, "image/jpeg");
            } catch (RuntimeException e) {
                // Не сохранили копию — не беда, отдадим то, что получилось.
            }
            return new ObjectContent(bytes, "image/jpeg");
        } catch (IOException e) {
            throw new FoodSaveException("STORAGE_ERROR", "Не удалось подготовить превью: " + e.getMessage());
        }
    }

    public record ObjectContent(byte[] bytes, String contentType) {}

    public String publicBaseUrl() { return props.getMinio().getPublicBaseUrl(); }

    private void putObject(String bucket, String key, byte[] data, String contentType) {
        try {
            minio.putObject(PutObjectArgs.builder()
                    .bucket(bucket)
                    .object(key)
                    .stream(new ByteArrayInputStream(data), data.length, -1)
                    .contentType(contentType)
                    .build());
        } catch (Exception e) {
            throw new FoodSaveException("STORAGE_WRITE_FAILED", e.getMessage());
        }
    }

    /**
     * Кодировщики ImageIO регистрируются через ServiceLoader того загрузчика,
     * который был у потока при первом обращении к ImageIO. В собранном jar
     * это не всегда загрузчик приложения — и WebP-кодировщик то находился,
     * то нет: загрузка аватара падала с «No WebP writer found» через раз.
     * Регистрируем плагины явно при старте, загрузчиком приложения.
     */
    @jakarta.annotation.PostConstruct
    void registerImagePlugins() {
        scanPlugins();
    }

    private static synchronized void scanPlugins() {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(FileService.class.getClassLoader());
            ImageIO.scanForPlugins();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    /**
     * WebP-кодировщик берёт только обычные 8-битные RGB/ARGB картинки. PNG с
     * 16 битами на канал, серые и палитровые PNG декодируются в другие типы,
     * и {@code ImageIO.write} молча возвращал false — отсюда «No WebP writer
     * found» на части аватаров. Приводим картинку к 8-битному виду до кодирования.
     */
    private static BufferedImage toEncodable(BufferedImage img) {
        int type = img.getType();
        if (type == BufferedImage.TYPE_INT_RGB || type == BufferedImage.TYPE_INT_ARGB
                || type == BufferedImage.TYPE_3BYTE_BGR || type == BufferedImage.TYPE_4BYTE_ABGR) {
            return img;
        }
        boolean alpha = img.getColorModel().hasAlpha();
        BufferedImage copy = new BufferedImage(img.getWidth(), img.getHeight(),
                alpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = copy.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.dispose();
        return copy;
    }

    private byte[] encodeWebp(BufferedImage source) throws IOException {
        BufferedImage img = toEncodable(source);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "webp", out)) {
            // Кодировщик потерялся из реестра — пересканируем и пробуем ещё раз.
            scanPlugins();
            out.reset();
            if (!ImageIO.write(img, "webp", out)) {
                throw new FoodSaveException("WEBP_ENCODER_MISSING", "Не удалось обработать картинку, попробуйте ещё раз");
            }
        }
        return out.toByteArray();
    }

    private String safeOriginalName(String name) {
        if (name == null || name.isBlank()) return "upload";
        return name.length() > 500 ? name.substring(0, 500) : name;
    }
}
