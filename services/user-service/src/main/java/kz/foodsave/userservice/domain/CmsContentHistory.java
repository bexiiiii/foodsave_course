package kz.foodsave.userservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/** Опубликованная редакция CMS-документа (снимок на момент публикации). */
@Entity
@Table(name = "cms_content_history", schema = "users")
public class CmsContentHistory {

    @Id
    private UUID id;

    @Column(name = "content_id", nullable = false)
    private UUID contentId;

    @Column(name = "content_key", nullable = false, length = 48)
    private String contentKey;

    @Column(nullable = false, length = 5)
    private String locale;

    @Column(nullable = false)
    private int version;

    @Column(length = 255)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_by_name", length = 255)
    private String updatedByName;

    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;

    protected CmsContentHistory() {}

    public static CmsContentHistory of(CmsContent c) {
        CmsContentHistory h = new CmsContentHistory();
        h.id = UUID.randomUUID();
        h.contentId = c.getId();
        h.contentKey = c.getContentKey();
        h.locale = c.getLocale();
        h.version = c.getVersion();
        h.title = c.getTitle();
        h.body = c.getBody();
        h.updatedBy = c.getUpdatedBy();
        h.updatedByName = c.getUpdatedByName();
        h.publishedAt = c.getUpdatedAt() == null ? Instant.now() : c.getUpdatedAt();
        return h;
    }

    public UUID getId() { return id; }
    public UUID getContentId() { return contentId; }
    public String getContentKey() { return contentKey; }
    public String getLocale() { return locale; }
    public int getVersion() { return version; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public UUID getUpdatedBy() { return updatedBy; }
    public String getUpdatedByName() { return updatedByName; }
    public Instant getPublishedAt() { return publishedAt; }
}
