package kz.foodsave.partnerservice.api.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.domain.PartnerStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

public final class PartnerDtos {
    private PartnerDtos() {}

    public record RegisterRequest(
            @NotBlank @Size(max = 255) String name,
            @NotNull UUID cityId,
            UUID categoryId,
            @Size(max = 500) String address,
            @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
            @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
            String locale
    ) {}

    /** Заведение, заведённое администратором: владельца привяжут позже. */
    public record AdminCreateRequest(
            @NotBlank @Size(max = 255) String name,
            @NotNull UUID cityId,
            UUID categoryId,
            @Size(max = 500) String address,
            @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
            @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
            /** Уже созданный auth-service аккаунт владельца. */
            UUID ownerKeycloakUserId,
            /** Категория из общего каталога: bakery, cafe, restaurant и т.д. */
            @Size(max = 100) String categorySlug,
            /** Один график при заведении: его копируем на всю неделю. */
            LocalTime openingTime,
            LocalTime closingTime,
            String locale,
            /** Сразу пустить в продажу или оставить на модерации. */
            Boolean activate,
            /** Логин владельца — только для показа в карточке. */
            @jakarta.validation.constraints.Email @Size(max = 255) String ownerEmail,
            /** Телефон заведения для связи. */
            @jakarta.validation.constraints.Pattern(regexp = "^[+0-9()\\-\\s]{5,32}$", message = "Неверный формат телефона")
            String contactPhone,
            /** Почта заведения для связи (не логин владельца). */
            @jakarta.validation.constraints.Email @Size(max = 255) String contactEmail,
            @Size(max = 4000) String description,
            /** Ссылки из POST /api/v1/files/upload (bucket partner-images). */
            @Size(max = 500) String logoUrl,
            @Size(max = 500) String coverUrl
    ) {
        /** Прежняя форма запроса — без контактов, описания и картинок. */
        public AdminCreateRequest(String name, UUID cityId, UUID categoryId, String address,
                                  BigDecimal latitude, BigDecimal longitude, UUID ownerKeycloakUserId,
                                  String categorySlug, LocalTime openingTime, LocalTime closingTime,
                                  String locale, Boolean activate, String ownerEmail) {
            this(name, cityId, categoryId, address, latitude, longitude, ownerKeycloakUserId, categorySlug,
                    openingTime, closingTime, locale, activate, ownerEmail, null, null, null, null, null);
        }
    }

    public record UpdateRequest(
            @Size(max = 255) String name,
            @Size(max = 500) String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String posType,
            /** Обложка — ссылка из POST /api/v1/files/upload (bucket partner-images). Пустая строка — убрать. */
            @Size(max = 500) String coverUrl,
            @Size(max = 500) String logoUrl,
            /** Галерея, до 10 фото. Передали — заменяет целиком. */
            @Size(max = 10) java.util.List<@Size(max = 500) String> photoUrls,
            /** Только для админа: город и категория из каталога (slug). Самому заведению не применяются. */
            UUID cityId,
            @Size(max = 100) String categorySlug,
            /** Только для админа: контакты и описание. Пустая строка — стереть. */
            @jakarta.validation.constraints.Pattern(regexp = "^$|^[+0-9()\\-\\s]{5,32}$", message = "Неверный формат телефона")
            String contactPhone,
            @jakarta.validation.constraints.Email @Size(max = 255) String contactEmail,
            @Size(max = 4000) String description,
            /**
             * Основная категория еды — слаг из GET /catalog/categories?kind=DISH.
             * Меняет и само заведение, и админ. Пустая строка — убрать.
             */
            @Size(max = 100) String mainFoodCategory
    ) {
        /** Прежняя форма запроса — без основной категории еды. */
        public UpdateRequest(String name, String address, BigDecimal latitude, BigDecimal longitude,
                             String posType, String coverUrl, String logoUrl, java.util.List<String> photoUrls,
                             UUID cityId, String categorySlug, String contactPhone, String contactEmail,
                             String description) {
            this(name, address, latitude, longitude, posType, coverUrl, logoUrl, photoUrls, cityId,
                    categorySlug, contactPhone, contactEmail, description, null);
        }
    }

    /** Привязать к заведению владельца, уже созданного в auth-service. */
    public record AttachOwnerRequest(
            @NotNull UUID keycloakUserId,
            @jakarta.validation.constraints.Email @Size(max = 255) String email
    ) {}

    /** День недели ISO: 1 — понедельник, 7 — воскресенье. */
    public record DayHours(
            @NotNull @jakarta.validation.constraints.Min(1) @jakarta.validation.constraints.Max(7) Short dayOfWeek,
            boolean working,
            LocalTime openTime,
            LocalTime closeTime
    ) {
        public static DayHours from(kz.foodsave.partnerservice.domain.PartnerHours h) {
            return new DayHours(h.getDayOfWeek(), h.isWorking(), h.getOpenTime(), h.getCloseTime());
        }
    }

    public record HoursUpdateRequest(
            @NotNull @Size(min = 1, max = 7) java.util.List<@jakarta.validation.Valid DayHours> days
    ) {}

    /**
     * Карточка для админки: всё из {@link PartnerResponse} плюс slug категории
     * и владелец. Отдельная запись, чтобы владелец не утёк в публичные ответы.
     */
    public record AdminPartnerResponse(
            UUID id,
            String foodsaveId,
            String name,
            String slug,
            UUID cityId,
            UUID categoryId,
            String categorySlug,
            PartnerStatus status,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String posType,
            String locale,
            boolean active,
            Instant createdAt,
            String logoUrl,
            String coverUrl,
            java.util.List<String> photoUrls,
            UUID ownerKeycloakUserId,
            String ownerEmail,
            String ownerName,
            String contactPhone,
            String contactEmail,
            String description
    ) {
        public static AdminPartnerResponse from(Partner p, String categorySlug) {
            return from(p, categorySlug, p.getOwnerEmail(), null);
        }

        public static AdminPartnerResponse from(Partner p, String categorySlug,
                                                String ownerEmail, String ownerName) {
            return new AdminPartnerResponse(
                    p.getId(), p.getFoodsaveId(), p.getName(), p.getSlug(),
                    p.getCityId(), p.getCategoryId(), categorySlug, p.getStatus(),
                    p.getAddress(), p.getLatitude(), p.getLongitude(),
                    p.getPosType(), p.getLocale(), p.isActive(), p.getCreatedAt(),
                    p.getLogoUrl(), p.getCoverUrl(), p.getPhotoUrls(),
                    p.getKeycloakUserId(), ownerEmail, ownerName,
                    p.getContactPhone(), p.getContactEmail(), p.getDescription()
            );
        }
    }

    /**
     * Строка админского списка: все поля прежнего PartnerResponse на месте,
     * сверху — slug и название категории и название города, чтобы таблица
     * не ходила за ними отдельно.
     */
    public record AdminPartnerRow(
            UUID id,
            String foodsaveId,
            String name,
            String slug,
            UUID cityId,
            UUID categoryId,
            PartnerStatus status,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String posType,
            String locale,
            boolean active,
            Instant createdAt,
            String logoUrl,
            String coverUrl,
            java.util.List<String> photoUrls,
            String categorySlug,
            String categoryName,
            String cityName
    ) {
        public static AdminPartnerRow from(Partner p, kz.foodsave.partnerservice.domain.CuisineCategory category,
                                           String cityName) {
            return new AdminPartnerRow(
                    p.getId(), p.getFoodsaveId(), p.getName(), p.getSlug(),
                    p.getCityId(), p.getCategoryId(), p.getStatus(),
                    p.getAddress(), p.getLatitude(), p.getLongitude(),
                    p.getPosType(), p.getLocale(), p.isActive(), p.getCreatedAt(),
                    p.getLogoUrl(), p.getCoverUrl(), p.getPhotoUrls(),
                    category == null ? null : category.getSlug(),
                    category == null ? null : category.getName(),
                    cityName
            );
        }
    }

    /**
     * Запись журнала по заведению. Поля прежнего ответа (shared AuditLog) на месте;
     * beforeData / afterData — JSON-объекты как есть (или null).
     */
    public record AuditEntry(
            UUID id,
            UUID actorUserId,
            String actorRole,
            String action,
            String resourceType,
            UUID resourceId,
            boolean success,
            Instant createdAt,
            @com.fasterxml.jackson.annotation.JsonRawValue String beforeData,
            @com.fasterxml.jackson.annotation.JsonRawValue String afterData
    ) {}

    /** Документ заведения: договор, акт, прочее. downloadUrl — ссылка file-service на сам файл. */
    /**
     * Документ заведения. Постоянной ссылки у новых документов нет: для скачивания
     * клиент берёт ссылку на 5 минут в GET /api/v1/admin/files/documents/url?key={fileKey}.
     * downloadUrl заполнен только у старых записей (legacyPublic = true) — их файл
     * лежит в публичном бакете, его стоит перезагрузить в закрытое хранилище.
     */
    public record DocumentResponse(
            UUID id,
            UUID partnerId,
            kz.foodsave.partnerservice.domain.PartnerDocument.Kind kind,
            String fileKey,
            String fileName,
            String downloadUrl,
            java.time.LocalDate signedAt,
            java.time.LocalDate validUntil,
            boolean expired,
            UUID uploadedBy,
            Instant createdAt,
            String contentType,
            Long sizeBytes,
            boolean legacyPublic
    ) {
        public static DocumentResponse from(kz.foodsave.partnerservice.domain.PartnerDocument d, java.time.LocalDate today) {
            boolean legacy = d.isLegacyPublic();
            return new DocumentResponse(d.getId(), d.getPartnerId(), d.getKind(), d.getFileKey(), d.getFileName(),
                    legacy ? d.getFileUrl() : null, d.getSignedAt(), d.getValidUntil(), d.isExpired(today),
                    d.getUploadedBy(), d.getCreatedAt(), d.getContentType(), d.getSizeBytes(), legacy);
        }
    }

    /**
     * Зарегистрировать документ: файл уже загружен в закрытое хранилище
     * POST /api/v1/admin/files/documents, сюда приходят fileKey, имя, тип и размер
     * из его ответа. fileUrl больше не принимается в хранение (поле оставлено
     * для совместимости и игнорируется).
     */
    public record DocumentCreateRequest(
            @NotNull kz.foodsave.partnerservice.domain.PartnerDocument.Kind kind,
            @NotBlank @Size(max = 255) String fileKey,
            @Size(max = 1000) String fileUrl,
            @NotBlank @Size(max = 255) String fileName,
            java.time.LocalDate signedAt,
            java.time.LocalDate validUntil,
            @Size(max = 128) String contentType,
            @jakarta.validation.constraints.PositiveOrZero Long size
    ) {}

    public record StatusResponse(PartnerStatus status, boolean active) {}

    public record ModerationRequest(@Size(max = 500) String reason) {}

    public record PartnerResponse(
            UUID id,
            String foodsaveId,
            String name,
            String slug,
            UUID cityId,
            UUID categoryId,
            PartnerStatus status,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String posType,
            String locale,
            boolean active,
            Instant createdAt,
            String logoUrl,
            String coverUrl,
            java.util.List<String> photoUrls,
            /** Основная категория еды — слаг каталога с kind=DISH, null — не выбрана. */
            String mainFoodCategory
    ) {
        public static PartnerResponse from(Partner p) {
            return new PartnerResponse(
                    p.getId(), p.getFoodsaveId(), p.getName(), p.getSlug(),
                    p.getCityId(), p.getCategoryId(), p.getStatus(),
                    p.getAddress(), p.getLatitude(), p.getLongitude(),
                    p.getPosType(), p.getLocale(), p.isActive(), p.getCreatedAt(),
                    p.getLogoUrl(), p.getCoverUrl(), p.getPhotoUrls(), p.getMainFoodCategory()
            );
        }
    }
}
