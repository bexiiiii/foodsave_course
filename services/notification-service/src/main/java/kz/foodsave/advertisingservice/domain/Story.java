package kz.foodsave.advertisingservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "stories", schema = "advertising")
public class Story {

    public enum MediaType { IMAGE, VIDEO }
    public enum Status { DRAFT, PENDING_MODERATION, ACTIVE, PAUSED, ENDED, REJECTED }

    @Id
    private UUID id;

    @Column(name = "partner_id")
    private UUID partnerId;            // NULL = платформенная сторис

    @Column(nullable = false, length = 255)
    private String title;

    @Column(length = 500)
    private String subtitle;

    @Column(name = "media_url", nullable = false, length = 1024)
    private String mediaUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "media_type", nullable = false, length = 16)
    private MediaType mediaType = MediaType.IMAGE;

    @Column(name = "cta_text", length = 64)
    private String ctaText;

    @Column(name = "deep_link", length = 500)
    private String deepLink;

    @Column(length = 5)
    private String locale;

    @Column(name = "city_id")
    private UUID cityId;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder = 100;

    @Enumerated(EnumType.STRING)
    // PENDING_MODERATION — 18 символов: колонка расширена до 32 (v1.2.0).
    @Column(nullable = false, length = 32)
    private Status status = Status.DRAFT;

    @Column(name = "moderation_note", columnDefinition = "text")
    private String moderationNote;

    @Column(name = "view_count", nullable = false)
    private long viewCount = 0;

    @Column(name = "click_count", nullable = false)
    private long clickCount = 0;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Story() {}

    public Story(UUID partnerId, String title, String mediaUrl, MediaType mediaType,
                 Instant startsAt, Instant endsAt, UUID createdBy) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.title = title;
        this.mediaUrl = mediaUrl;
        if (mediaType != null) this.mediaType = mediaType;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.createdBy = createdBy;
        // Платформенная сторис (admin) — сразу ACTIVE; партнёрская — на модерацию
        this.status = partnerId == null ? Status.ACTIVE : Status.PENDING_MODERATION;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public boolean isLiveNow() {
        Instant now = Instant.now();
        return status == Status.ACTIVE && !now.isBefore(startsAt) && !now.isAfter(endsAt);
    }

    public void activate()  { this.status = Status.ACTIVE; touch(); }
    public void pause()     { this.status = Status.PAUSED; touch(); }
    public void end()       { this.status = Status.ENDED; touch(); }
    public void reject(String note) { this.status = Status.REJECTED; this.moderationNote = note; touch(); }

    public void incrementView()  { this.viewCount++; }
    public void incrementClick() { this.clickCount++; }
    public void touch() { this.updatedAt = Instant.now(); }

    public void edit(String title, String subtitle, String mediaUrl, String ctaText,
                     String deepLink, UUID cityId, Instant startsAt, Instant endsAt,
                     Integer sortOrder) {
        edit(title, subtitle, mediaUrl, ctaText, deepLink, cityId, false, startsAt, endsAt, sortOrder);
    }

    /**
     * Правка админом. Пустая строка в текстовом поле очищает его, а
     * {@code clearCity} снимает привязку к городу — иначе null нельзя отличить
     * от «не трогать».
     */
    public void edit(String title, String subtitle, String mediaUrl, String ctaText,
                     String deepLink, UUID cityId, boolean clearCity, Instant startsAt, Instant endsAt,
                     Integer sortOrder) {
        Instant nextStart = startsAt == null ? this.startsAt : startsAt;
        Instant nextEnd = endsAt == null ? this.endsAt : endsAt;
        if (nextEnd.isBefore(nextStart)) {
            throw new IllegalArgumentException("ends_at must be after starts_at");
        }
        if (title != null) this.title = title;
        if (subtitle != null) this.subtitle = subtitle.isBlank() ? null : subtitle;
        if (mediaUrl != null && !mediaUrl.isBlank()) this.mediaUrl = mediaUrl;
        if (ctaText != null) this.ctaText = ctaText.isBlank() ? null : ctaText;
        if (deepLink != null) this.deepLink = deepLink.isBlank() ? null : deepLink.trim();
        if (clearCity) this.cityId = null;
        else if (cityId != null) this.cityId = cityId;
        this.startsAt = nextStart;
        this.endsAt = nextEnd;
        if (sortOrder != null) this.sortOrder = sortOrder;
        touch();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public String getTitle() { return title; }
    public String getSubtitle() { return subtitle; }
    public String getMediaUrl() { return mediaUrl; }
    public MediaType getMediaType() { return mediaType; }
    public String getCtaText() { return ctaText; }
    public String getDeepLink() { return deepLink; }
    public String getLocale() { return locale; }
    public void setLocale(String locale) { this.locale = locale; }
    public UUID getCityId() { return cityId; }
    public void setCityId(UUID cityId) { this.cityId = cityId; }
    public int getSortOrder() { return sortOrder; }
    public Status getStatus() { return status; }
    public String getModerationNote() { return moderationNote; }
    public long getViewCount() { return viewCount; }
    public long getClickCount() { return clickCount; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public Instant getCreatedAt() { return createdAt; }
}
