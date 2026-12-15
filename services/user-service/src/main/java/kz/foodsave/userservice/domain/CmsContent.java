package kz.foodsave.userservice.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "cms_content", schema = "users")
public class CmsContent {

    @Id
    private UUID id;

    @Column(name = "content_key", nullable = false, length = 48)
    private String contentKey;

    @Column(nullable = false, length = 5)
    private String locale = "ru";

    @Column(length = 255)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Column(nullable = false)
    private int version = 1;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_by_name", length = 255)
    private String updatedByName;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected CmsContent() {}

    public CmsContent(String contentKey, String locale, String title, String body, UUID updatedBy,
                      String updatedByName) {
        this(contentKey, locale, title, body, updatedBy);
        this.updatedByName = updatedByName;
    }

    public CmsContent(String contentKey, String locale, String title, String body, UUID updatedBy) {
        this.id = UUID.randomUUID();
        this.contentKey = contentKey;
        this.locale = locale == null ? "ru" : locale;
        this.title = title;
        this.body = body;
        this.version = 1;
        this.updatedBy = updatedBy;
        this.updatedAt = Instant.now();
    }

    public void update(String title, String body, UUID by, String byName) {
        update(title, body, by);
        this.updatedByName = byName;
    }

    public void update(String title, String body, UUID by) {
        this.updatedByName = null;
        this.title = title;
        this.body = body;
        this.version++;
        this.updatedBy = by;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getContentKey() { return contentKey; }
    public String getLocale() { return locale; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public int getVersion() { return version; }
    public Instant getUpdatedAt() { return updatedAt; }
    /** Кто опубликовал — только для админки, в публичный ответ не попадает. */
    @JsonIgnore
    public UUID getUpdatedBy() { return updatedBy; }
    @JsonIgnore
    public String getUpdatedByName() { return updatedByName; }
}
