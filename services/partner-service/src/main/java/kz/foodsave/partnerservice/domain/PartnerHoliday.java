package kz.foodsave.partnerservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

@Entity
@Table(name = "partner_holidays", schema = "partners")
public class PartnerHoliday {

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "holiday_date", nullable = false)
    private LocalDate holidayDate;

    @Column(nullable = false)
    private boolean closed = true;

    @Column(name = "open_time", columnDefinition = "time")
    @jakarta.persistence.Convert(converter = WallClockTimeConverter.class)
    @org.hibernate.annotations.ColumnTransformer(read = "open_time::text", write = "CAST(? AS time)")
    private LocalTime openTime;

    @Column(name = "close_time", columnDefinition = "time")
    @jakarta.persistence.Convert(converter = WallClockTimeConverter.class)
    @org.hibernate.annotations.ColumnTransformer(read = "close_time::text", write = "CAST(? AS time)")
    private LocalTime closeTime;

    protected PartnerHoliday() {}

    public PartnerHoliday(UUID partnerId, LocalDate date, boolean closed, LocalTime open, LocalTime close) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.holidayDate = date;
        this.closed = closed;
        this.openTime = open;
        this.closeTime = close;
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public LocalDate getHolidayDate() { return holidayDate; }
    public boolean isClosed() { return closed; }
    public LocalTime getOpenTime() { return openTime; }
    public LocalTime getCloseTime() { return closeTime; }
}
