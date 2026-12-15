package kz.foodsave.boxservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@Table(name = "box_schedule_rules", schema = "boxes")
public class BoxScheduleRule {

    /** Горизонт поиска следующего запуска (дней). */
    private static final int HORIZON_DAYS = 366;

    @Id
    private UUID id;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "template_id", nullable = false)
    private UUID templateId;

    @Column(nullable = false, length = 255)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Cadence cadence;

    @Column(name = "weekdays_mask", nullable = false)
    private int weekdaysMask = 0;   // бит 0=Пн ... 6=Вс

    @Column(name = "interval_days")
    private Integer intervalDays;

    @Column(name = "run_time", nullable = false)
    private LocalTime runTime;

    @Column(nullable = false)
    private int quantity = 1;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "next_run_at")
    private Instant nextRunAt;

    @Column(name = "last_run_at")
    private Instant lastRunAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected BoxScheduleRule() {}

    public BoxScheduleRule(UUID partnerId, UUID templateId, String name, Cadence cadence,
                           int weekdaysMask, Integer intervalDays, LocalTime runTime, int quantity,
                           LocalDate startDate, LocalDate endDate, boolean active) {
        this.id = UUID.randomUUID();
        this.partnerId = partnerId;
        this.templateId = templateId;
        this.name = name;
        this.cadence = cadence;
        this.weekdaysMask = weekdaysMask;
        this.intervalDays = intervalDays;
        this.runTime = runTime;
        this.quantity = Math.max(quantity, 1);
        this.startDate = startDate;
        this.endDate = endDate;
        this.active = active;
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        this.nextRunAt = computeNextRun(now);
    }

    public void touch() { this.updatedAt = Instant.now(); }

    /** Пересчитать nextRunAt строго после момента {@code after}. */
    public void recomputeNextRun(Instant after) {
        this.nextRunAt = computeNextRun(after);
        touch();
    }

    public void markRan(Instant ranAt) {
        this.lastRunAt = ranAt;
        this.nextRunAt = computeNextRun(ranAt);
        touch();
    }

    /** Следующий запуск строго после {@code after}, либо null если правило выдохлось. */
    private static final ZoneId KZ = ZoneId.of("Asia/Almaty");

    public Instant computeNextRun(Instant after) {
        if (!active) return null;
        // runTime и дни недели — местные (партнёр вводит «18:00» по Алматы). Раньше считалось
        // в UTC, и бокс на 18:00 создавался в 23:00, а день недели определялся по UTC-дате.
        LocalDate afterDate = after.atZone(KZ).toLocalDate();
        LocalDate cursor = startDate.isAfter(afterDate) ? startDate : afterDate;
        for (int i = 0; i < HORIZON_DAYS; i++) {
            LocalDate date = cursor.plusDays(i);
            if (endDate != null && date.isAfter(endDate)) return null;
            if (!matches(date)) continue;
            Instant candidate = date.atTime(runTime).atZone(KZ).toInstant();
            if (candidate.isAfter(after)) return candidate;
        }
        return null;
    }

    private boolean matches(LocalDate date) {
        return switch (cadence) {
            case DAILY -> true;
            case WEEKDAYS -> {
                int bit = date.getDayOfWeek().getValue() - 1; // Mon=0..Sun=6
                yield (weekdaysMask & (1 << bit)) != 0;
            }
            case INTERVAL -> {
                int n = (intervalDays == null || intervalDays <= 0) ? 1 : intervalDays;
                long days = java.time.temporal.ChronoUnit.DAYS.between(startDate, date);
                yield days >= 0 && days % n == 0;
            }
        };
    }

    public void setActive(boolean active) {
        this.active = active;
        if (active && nextRunAt == null) {
            this.nextRunAt = computeNextRun(Instant.now());
        } else if (!active) {
            this.nextRunAt = null;
        }
        touch();
    }

    public UUID getId() { return id; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getTemplateId() { return templateId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; touch(); }
    public Cadence getCadence() { return cadence; }
    public int getWeekdaysMask() { return weekdaysMask; }
    public Integer getIntervalDays() { return intervalDays; }
    public LocalTime getRunTime() { return runTime; }
    public int getQuantity() { return quantity; }
    public void setQuantity(int quantity) { this.quantity = Math.max(quantity, 1); touch(); }
    public LocalDate getStartDate() { return startDate; }
    public LocalDate getEndDate() { return endDate; }
    public boolean isActive() { return active; }
    public Instant getNextRunAt() { return nextRunAt; }
    public Instant getLastRunAt() { return lastRunAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
