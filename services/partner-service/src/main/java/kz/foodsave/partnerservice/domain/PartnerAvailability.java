package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "partner_availability", schema = "partners")
public class PartnerAvailability {

    @Id
    @Column(name = "partner_id")
    private UUID partnerId;

    @Column(name = "accepting_orders", nullable = false)
    private boolean acceptingOrders = true;

    @Column(name = "temp_close_reason", length = 255)
    private String tempCloseReason;

    @Column(name = "temp_close_until")
    private Instant tempCloseUntil;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected PartnerAvailability() {}

    public PartnerAvailability(UUID partnerId) {
        this.partnerId = partnerId;
        this.acceptingOrders = true;
        this.updatedAt = Instant.now();
    }

    public void setAcceptingOrders(boolean accepting) {
        this.acceptingOrders = accepting;
        // Ручное включение/выключение отменяет временное закрытие. Иначе после
        // истёкшего temp_close_until выключение игнорировалось: заведение
        // считалось открытым, хотя владелец выключил приём.
        this.tempCloseReason = null;
        this.tempCloseUntil = null;
        this.updatedAt = Instant.now();
    }

    public void tempClose(String reason, Instant until) {
        this.acceptingOrders = false;
        this.tempCloseReason = reason;
        this.tempCloseUntil = until;
        this.updatedAt = Instant.now();
    }

    public UUID getPartnerId() { return partnerId; }
    public boolean isAcceptingOrders() { return acceptingOrders; }
    public String getTempCloseReason() { return tempCloseReason; }
    public Instant getTempCloseUntil() { return tempCloseUntil; }
    public Instant getUpdatedAt() { return updatedAt; }
}
