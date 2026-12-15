package kz.foodsave.notificationservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "templates", schema = "notifications")
public class NotificationTemplate {

    @Embeddable
    public static class Pk implements Serializable {
        @Column(nullable = false, length = 64)
        private String id;

        @Column(nullable = false, length = 5)
        private String locale;

        @Column(nullable = false, length = 16)
        private String channel;

        public Pk() {}
        public Pk(String id, String locale, String channel) {
            this.id = id;
            this.locale = locale;
            this.channel = channel;
        }

        public String getId() { return id; }
        public String getLocale() { return locale; }
        public String getChannel() { return channel; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Pk pk)) return false;
            return java.util.Objects.equals(id, pk.id)
                    && java.util.Objects.equals(locale, pk.locale)
                    && java.util.Objects.equals(channel, pk.channel);
        }
        @Override
        public int hashCode() { return java.util.Objects.hash(id, locale, channel); }
    }

    @EmbeddedId
    private Pk pk;

    @Column(length = 500)
    private String title;

    @Column(nullable = false, columnDefinition = "text")
    private String body;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Системный текст до первой правки из админки; null — ещё не правили. */
    @Column(name = "default_title", length = 500)
    private String defaultTitle;

    @Column(name = "default_body", columnDefinition = "text")
    private String defaultBody;

    /** Язык, которого не было в системе: его добавил админ, «вернуть исходный» = удалить. */
    @Column(name = "admin_created", nullable = false)
    private boolean adminCreated = false;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_by_name", length = 255)
    private String updatedByName;

    protected NotificationTemplate() {}

    public NotificationTemplate(Pk pk, String title, String body) {
        this.pk = pk;
        this.title = title;
        this.body = body;
        this.updatedAt = Instant.now();
    }

    /** Новый язык шаблона, добавленный из админки. */
    public static NotificationTemplate addedByAdmin(Pk pk, String title, String body, UUID by, String byName) {
        NotificationTemplate t = new NotificationTemplate(pk, title, body);
        t.adminCreated = true;
        t.updatedBy = by;
        t.updatedByName = byName;
        return t;
    }

    /** Правка из админки: перед первой правкой системный текст запоминается. */
    public void edit(String title, String body, UUID by, String byName) {
        if (!adminCreated && defaultBody == null) {
            this.defaultTitle = this.title;
            this.defaultBody = this.body;
        }
        this.title = title;
        this.body = body;
        this.updatedBy = by;
        this.updatedByName = byName;
        this.updatedAt = Instant.now();
    }

    /** Вернуть системный текст. false — возвращать нечего (не правили или язык добавил админ). */
    public boolean resetToDefault(UUID by, String byName) {
        if (adminCreated || defaultBody == null) return false;
        this.title = defaultTitle;
        this.body = defaultBody;
        this.updatedBy = by;
        this.updatedByName = byName;
        this.updatedAt = Instant.now();
        return true;
    }

    /** Системный заголовок: снимок до правки или текущий, если не правили; null — язык добавил админ. */
    public String systemTitle() { return adminCreated ? null : defaultBody == null ? title : defaultTitle; }
    public String systemBody() { return adminCreated ? null : defaultBody == null ? body : defaultBody; }
    /** Текст отличается от системного. */
    public boolean customized() {
        return adminCreated || (defaultBody != null
                && (!java.util.Objects.equals(defaultBody, body) || !java.util.Objects.equals(defaultTitle, title)));
    }

    public Pk getPk() { return pk; }
    public Instant getUpdatedAt() { return updatedAt; }
    public boolean isAdminCreated() { return adminCreated; }
    public UUID getUpdatedBy() { return updatedBy; }
    public String getUpdatedByName() { return updatedByName; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public void setTitle(String title) { this.title = title; this.updatedAt = Instant.now(); }
    public void setBody(String body) { this.body = body; this.updatedAt = Instant.now(); }
}
