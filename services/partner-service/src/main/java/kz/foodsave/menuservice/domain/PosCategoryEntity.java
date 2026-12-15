package kz.foodsave.menuservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "pos_categories", schema = "menu")
public class PosCategoryEntity {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "external_id", nullable = false, length = 128)
    private String externalId;

    @Column(name = "parent_external_id", length = 128)
    private String parentExternalId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "is_hidden", nullable = false)
    private boolean hidden;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PosCategoryEntity() {}

    public PosCategoryEntity(UUID partnerId, String externalId, String parentExternalId,
                             String name, int sortOrder, boolean hidden) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.externalId = externalId;
        this.parentExternalId = parentExternalId;
        this.name = name;
        this.sortOrder = sortOrder;
        this.hidden = hidden;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void update(String parentExternalId, String name, int sortOrder, boolean hidden) {
        this.parentExternalId = parentExternalId;
        this.name = name;
        this.sortOrder = sortOrder;
        this.hidden = hidden;
        this.updatedAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public String getExternalId() { return externalId; }
    public String getParentExternalId() { return parentExternalId; }
    public String getName() { return name; }
    public int getSortOrder() { return sortOrder; }
    public boolean isHidden() { return hidden; }
}
