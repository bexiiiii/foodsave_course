package kz.foodsave.boxservice.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kz.foodsave.boxservice.domain.BoxChangeHistory;
import kz.foodsave.boxservice.domain.BoxMetrics;
import kz.foodsave.boxservice.domain.BoxScheduleRule;
import kz.foodsave.boxservice.domain.BoxScheduleRun;
import kz.foodsave.boxservice.domain.BoxTemplate;
import kz.foodsave.boxservice.domain.Cadence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

public final class TemplateScheduleDtos {

    private TemplateScheduleDtos() {}

    // ---------- Templates ----------

    public record CreateTemplateRequest(
            @NotBlank @Size(max = 255) String name,
            @Size(max = 64) String category,
            String description,
            @Size(max = 500) String imageUrl,
            String pickupRules,
            BigDecimal defaultPrice,
            BigDecimal defaultDiscountPercent,
            @Positive int defaultQuantity,
            Integer defaultPickupDurationMinutes,
            /** Состав шаблона; null — пусто. */
            List<BoxTemplate.Item> items) {}

    public record UpdateTemplateRequest(
            @Size(max = 255) String name,
            @Size(max = 64) String category,
            String description,
            @Size(max = 500) String imageUrl,
            String pickupRules,
            BigDecimal defaultPrice,
            BigDecimal defaultDiscountPercent,
            Integer defaultQuantity,
            Integer defaultPickupDurationMinutes,
            /** Состав шаблона; null — не менять. */
            List<BoxTemplate.Item> items) {}

    public record CreateBoxFromTemplateRequest(
            String title,
            BigDecimal price,
            Integer quantity,
            @NotNull Instant pickupWindowStart,
            @NotNull Instant pickupWindowEnd) {}

    public record TemplateResponse(
            UUID id, UUID partnerId, String name, String category, String description,
            String imageUrl, String pickupRules, BigDecimal defaultPrice,
            BigDecimal defaultDiscountPercent, int defaultQuantity, int defaultPickupDurationMinutes,
            boolean archived, Instant lastUsedAt, Instant createdAt, List<BoxTemplate.Item> items) {

        public static TemplateResponse from(BoxTemplate t) {
            return new TemplateResponse(t.getId(), t.getPartnerId(), t.getName(), t.getCategory(),
                    t.getDescription(), t.getImageUrl(), t.getPickupRules(), t.getDefaultPrice(),
                    t.getDefaultDiscountPercent(), t.getDefaultQuantity(), t.getDefaultPickupDurationMinutes(),
                    t.isArchived(), t.getLastUsedAt(), t.getCreatedAt(), t.getItems());
        }
    }

    // ---------- Schedule rules ----------

    public record CreateRuleRequest(
            @NotNull UUID templateId,
            @NotBlank @Size(max = 255) String name,
            @NotNull Cadence cadence,
            int weekdaysMask,
            Integer intervalDays,
            @NotNull LocalTime runTime,
            @Positive int quantity,
            @NotNull LocalDate startDate,
            LocalDate endDate,
            boolean active) {}

    public record RuleResponse(
            UUID id, UUID partnerId, UUID templateId, String name, String cadence,
            int weekdaysMask, Integer intervalDays, LocalTime runTime, int quantity,
            LocalDate startDate, LocalDate endDate, boolean active,
            Instant nextRunAt, Instant lastRunAt, Instant createdAt) {

        public static RuleResponse from(BoxScheduleRule r) {
            return new RuleResponse(r.getId(), r.getPartnerId(), r.getTemplateId(), r.getName(),
                    r.getCadence().name(), r.getWeekdaysMask(), r.getIntervalDays(), r.getRunTime(),
                    r.getQuantity(), r.getStartDate(), r.getEndDate(), r.isActive(),
                    r.getNextRunAt(), r.getLastRunAt(), r.getCreatedAt());
        }
    }

    public record RunResponse(
            UUID id, UUID ruleId, UUID partnerId, Instant ranAt,
            UUID createdBoxId, String status, String error) {

        public static RunResponse from(BoxScheduleRun r) {
            return new RunResponse(r.getId(), r.getRuleId(), r.getPartnerId(), r.getRanAt(),
                    r.getCreatedBoxId(), r.getStatus(), r.getError());
        }
    }

    // ---------- Metrics + history ----------

    public record MetricsResponse(UUID boxId, long views, long clicks, Instant updatedAt) {
        public static MetricsResponse from(BoxMetrics m) {
            return new MetricsResponse(m.getBoxId(), m.getViews(), m.getClicks(), m.getUpdatedAt());
        }
    }

    public record HistoryResponse(
            UUID id, UUID boxId, String field, String oldValue, String newValue,
            UUID changedBy, Instant changedAt) {

        public static HistoryResponse from(BoxChangeHistory h) {
            return new HistoryResponse(h.getId(), h.getBoxId(), h.getField(), h.getOldValue(),
                    h.getNewValue(), h.getChangedBy(), h.getChangedAt());
        }
    }
}
