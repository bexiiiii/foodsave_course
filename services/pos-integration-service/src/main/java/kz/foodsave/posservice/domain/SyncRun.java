package kz.foodsave.posservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "sync_runs", schema = "pos")
public class SyncRun {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "adapter_name", nullable = false, length = 64)
    private String adapterName;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "items_synced", nullable = false)
    private int itemsSynced;

    @Column(name = "items_failed", nullable = false)
    private int itemsFailed;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    /** MANUAL — кнопка, SCHEDULED — по расписанию, WEBHOOK — касса сообщила об изменениях. */
    @Column(name = "sync_trigger", nullable = false, length = 16)
    private String trigger = "MANUAL";

    @Column(name = "categories_synced", nullable = false)
    private int categoriesSynced;

    @Column(name = "items_unchanged", nullable = false)
    private int itemsUnchanged;

    @Column(name = "items_removed", nullable = false)
    private int itemsRemoved;

    @Column(name = "actor_name", length = 255)
    private String actorName;

    @Column(columnDefinition = "text")
    private String note;

    protected SyncRun() {}

    /** Событие подключения в истории: CONNECTED, UPDATED или DISCONNECTED. */
    public static SyncRun event(UUID partnerId, String adapterName, String status, String trigger,
                                String actorName, String note) {
        SyncRun r = new SyncRun(partnerId, adapterName == null ? "" : adapterName, trigger);
        r.status = status;
        r.finishedAt = r.startedAt;
        r.actorName = actorName;
        r.note = note;
        return r;
    }

    public SyncRun(UUID partnerId, String adapterName) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.adapterName = adapterName;
        this.startedAt = Instant.now();
        this.status = "RUNNING";
    }

    public SyncRun(UUID partnerId, String adapterName, String trigger) {
        this(partnerId, adapterName);
        this.trigger = trigger;
    }

    public void counts(int categories, int unchanged, int removed) {
        this.categoriesSynced = categories;
        this.itemsUnchanged = unchanged;
        this.itemsRemoved = removed;
    }

    public void complete(int synced, int failed) {
        this.itemsSynced = synced;
        this.itemsFailed = failed;
        this.finishedAt = Instant.now();
        this.status = "SUCCESS";
    }

    public void fail(String error) {
        this.errorMessage = error;
        this.finishedAt = Instant.now();
        this.status = "FAILED";
    }

    public UUID getId() { return id; }
    public int getItemsSynced() { return itemsSynced; }
    public int getItemsFailed() { return itemsFailed; }
    public String getErrorMessage() { return errorMessage; }
    public UUID getPartnerId() { return partnerId; }
    public String getAdapterName() { return adapterName; }
    public String getStatus() { return status; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getFinishedAt() { return finishedAt; }
    public String getTrigger() { return trigger; }
    public String getActorName() { return actorName; }
    public String getNote() { return note; }
    public boolean isConnectionEvent() {
        return "CONNECTED".equals(status) || "UPDATED".equals(status) || "DISCONNECTED".equals(status);
    }
    public int getCategoriesSynced() { return categoriesSynced; }
    public int getItemsUnchanged() { return itemsUnchanged; }
    public int getItemsRemoved() { return itemsRemoved; }
}
