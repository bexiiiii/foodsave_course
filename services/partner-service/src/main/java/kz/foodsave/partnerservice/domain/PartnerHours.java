package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.io.Serializable;
import java.time.LocalTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "partner_hours", schema = "partners")
@IdClass(PartnerHours.Key.class)
public class PartnerHours {

    @Id
    @Column(name = "partner_id")
    private UUID partnerId;

    @Id
    @Column(name = "day_of_week")
    private short dayOfWeek;

    @Column(nullable = false)
    private boolean working = true;

    @Column(name = "open_time", columnDefinition = "time")
    @jakarta.persistence.Convert(converter = WallClockTimeConverter.class)
    @org.hibernate.annotations.ColumnTransformer(read = "open_time::text", write = "CAST(? AS time)")
    private LocalTime openTime;

    @Column(name = "close_time", columnDefinition = "time")
    @jakarta.persistence.Convert(converter = WallClockTimeConverter.class)
    @org.hibernate.annotations.ColumnTransformer(read = "close_time::text", write = "CAST(? AS time)")
    private LocalTime closeTime;

    protected PartnerHours() {}

    public PartnerHours(UUID partnerId, short dayOfWeek, boolean working, LocalTime open, LocalTime close) {
        this.partnerId = partnerId;
        this.dayOfWeek = dayOfWeek;
        this.working = working;
        this.openTime = open;
        this.closeTime = close;
    }

    public void set(boolean working, LocalTime open, LocalTime close) {
        this.working = working;
        this.openTime = open;
        this.closeTime = close;
    }

    public UUID getPartnerId() { return partnerId; }
    public short getDayOfWeek() { return dayOfWeek; }
    public boolean isWorking() { return working; }
    public LocalTime getOpenTime() { return openTime; }
    public LocalTime getCloseTime() { return closeTime; }

    public static class Key implements Serializable {
        private UUID partnerId;
        private short dayOfWeek;
        public Key() {}
        public Key(UUID partnerId, short dayOfWeek) { this.partnerId = partnerId; this.dayOfWeek = dayOfWeek; }
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key k)) return false;
            return dayOfWeek == k.dayOfWeek && Objects.equals(partnerId, k.partnerId);
        }
        @Override public int hashCode() { return Objects.hash(partnerId, dayOfWeek); }
    }
}
