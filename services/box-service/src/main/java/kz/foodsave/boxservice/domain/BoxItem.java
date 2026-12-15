package kz.foodsave.boxservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "box_items", schema = "boxes")
public class BoxItem {

    @Id
    private UUID id;

    @ManyToOne(fetch = jakarta.persistence.FetchType.LAZY)
    @JoinColumn(name = "box_id", nullable = false)
    private Box box;

    /** Позиция из меню. {@code null} — заведение вписало её руками, без кассы. */
    @Column(name = "menu_item_id")
    private UUID menuItemId;

    @Column(name = "name_snapshot", nullable = false, length = 255)
    private String nameSnapshot;

    @Column(name = "price_snapshot", nullable = false, precision = 12, scale = 2)
    private BigDecimal priceSnapshot;

    @Column(nullable = false)
    private int quantity = 1;

    protected BoxItem() {}

    public BoxItem(UUID menuItemId, String nameSnapshot, BigDecimal priceSnapshot, int quantity) {
        this.id = UUID.randomUUID();
        this.menuItemId = menuItemId;
        this.nameSnapshot = nameSnapshot;
        this.priceSnapshot = priceSnapshot;
        this.quantity = Math.max(1, quantity);
    }

    void attachTo(Box box) { this.box = box; }

    public UUID getId() { return id; }
    public UUID getMenuItemId() { return menuItemId; }
    public String getNameSnapshot() { return nameSnapshot; }
    public BigDecimal getPriceSnapshot() { return priceSnapshot; }
    public int getQuantity() { return quantity; }
}
