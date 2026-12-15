package kz.foodsave.shared.domain.softdelete;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.time.Instant;
import java.util.UUID;

/**
 * Отметка мягкого удаления. В FoodSave ничего не удаляется физически: строка
 * остаётся, админка показывает её серой и зачёркнутой с «Удалено · кто · когда · причина».
 *
 * <p>Колонки (Liquibase, в таблицу сущности):</p>
 * <pre>
 * ALTER TABLE &lt;schema&gt;.&lt;table&gt;
 *     ADD COLUMN IF NOT EXISTS deleted_at      TIMESTAMPTZ,
 *     ADD COLUMN IF NOT EXISTS deleted_by      UUID,
 *     ADD COLUMN IF NOT EXISTS deleted_by_name VARCHAR(255),
 *     ADD COLUMN IF NOT EXISTS delete_reason   TEXT;
 * </pre>
 *
 * <p>Подключение: {@code @Embedded private SoftDeletion deletion = new SoftDeletion();}
 * и {@code implements SoftDeletable}. Списки фильтруются через {@link SoftDeletes}.</p>
 */
@Embeddable
public class SoftDeletion {

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    @Column(name = "deleted_by_name", length = 255)
    private String deletedByName;

    @Column(name = "delete_reason", columnDefinition = "text")
    private String deleteReason;

    public SoftDeletion() {}

    /** Повторное удаление не перезаписывает, кто и когда удалил первым. */
    public void mark(UUID actorId, String actorName, String reason) {
        if (deletedAt != null) return;
        this.deletedAt = Instant.now();
        this.deletedBy = actorId;
        this.deletedByName = actorName == null || actorName.isBlank() ? null : actorName.trim();
        this.deleteReason = reason == null || reason.isBlank() ? null : reason.trim();
    }

    /** Восстановить удалённое. */
    public void clear() {
        this.deletedAt = null;
        this.deletedBy = null;
        this.deletedByName = null;
        this.deleteReason = null;
    }

    public boolean isDeleted() { return deletedAt != null; }
    public Instant getDeletedAt() { return deletedAt; }
    public UUID getDeletedBy() { return deletedBy; }
    public String getDeletedByName() { return deletedByName; }
    public String getDeleteReason() { return deleteReason; }
}
