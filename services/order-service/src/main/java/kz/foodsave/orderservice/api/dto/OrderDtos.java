package kz.foodsave.orderservice.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import kz.foodsave.orderservice.domain.Order;
import io.swagger.v3.oas.annotations.media.Schema;
import kz.foodsave.orderservice.domain.OrderStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public final class OrderDtos {
    private OrderDtos() {}

    public record CreateOrderRequest(
            @NotNull UUID boxId,
            /** Не прислали — 1. */
            @Positive Integer quantity,
            /**
             * Запомнить карту для следующих заказов. Отдельной привязки карты
             * у провайдера нет — токен выдаётся вместе с этой оплатой.
             * Не прислали — false: раньше поле было примитивом, и заказ без него падал с 400.
             */
            Boolean saveCard,
            /** Пока доступна только оплата наличными при получении: CASH. */
            String paymentMethod
    ) {
        public CreateOrderRequest(UUID boxId, Integer quantity, Boolean saveCard) {
            this(boxId, quantity, saveCard, "CASH");
        }

        public CreateOrderRequest {
            if (quantity == null) quantity = 1;
            if (saveCard == null) saveCard = false;
            if (paymentMethod == null || paymentMethod.isBlank()) paymentMethod = "CASH";
        }
    }

    /**
     * Причина покупателя не меняет Trust Score (тот считается по таймингу в
     * {@code cancelByCustomer}) — она только для саппорта и партнёра, чтобы
     * видеть, почему отменяют. reasonCode обязателен: CHANGED_MIND / TOO_FAR /
     * CANT_MAKE_IT / EXPECTED_DELIVERY / WRONG_BRANCH / WRONG_ITEM /
     * ACCIDENTAL / OTHER. Для OTHER обязателен комментарий не короче 15 символов.
     */
    public record CancelRequest(
            @NotBlank
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    allowableValues = {"CHANGED_MIND", "TOO_FAR", "CANT_MAKE_IT", "EXPECTED_DELIVERY",
                            "WRONG_BRANCH", "WRONG_ITEM", "ACCIDENTAL", "OTHER"},
                    description = "Причина отмены. Для OTHER обязателен комментарий не короче 15 символов")
            String reasonCode,
            @Size(max = 500)
            @Schema(description = "Обязателен для OTHER; минимум 15 символов")
            String comment
    ) {}

    /** Отмена заказа администратором: причина обязательна, покупателю она не показывается. */
    public record AdminStatusRequest(
            @NotBlank @Schema(description = "READY | NO_SHOW | COMPLETED") String status,
            @NotBlank @Size(max = 500) @Schema(description = "Почему меняем статус — видно в журнале заказа") String reason
    ) {}

    public record AdminCancelRequest(
            @NotBlank @Size(max = 500)
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Причина для поддержки и аудита. Сохраняется в cancellationComment, "
                            + "cancellationReasonCode = ADMIN_CANCELLED")
            String reason
    ) {}

    public record ValidateCodeRequest(
            @NotBlank @Size(min = 4, max = 8) String code
    ) {}

    /**
     * Код выдачи. У выданного заказа код тот же, но {@code used=true} —
     * приложение показывает его серым с пометкой «Выдан», а не ошибку.
     */
    public record CodeResponse(
            String code,
            Instant expiresAt,
            @Schema(description = "CONFIRMED / READY — код действует; COMPLETED — заказ уже выдан")
            OrderStatus status,
            @Schema(description = "true — по коду уже выдали заказ, повторно он не сработает")
            boolean used,
            Instant usedAt
    ) {
        public CodeResponse(String code, Instant expiresAt) {
            this(code, expiresAt, null, false, null);
        }
    }

    public record ValidateResponse(boolean valid, UUID orderId, OrderStatus statusAfter, String error) {}

    /** QR-токен самовывоза для покупателя. */
    public record PickupTokenResponse(
            String token,
            Instant expiresAt,
            OrderStatus status,
            @Schema(description = "true — заказ уже выдан, QR показывается для истории и не сканируется")
            boolean used,
            Instant usedAt
    ) {
        public PickupTokenResponse(String token, Instant expiresAt) {
            this(token, expiresAt, null, false, null);
        }
    }

    /** Скан QR/кода: детали заказа без смены статуса. */
    /**
     * Что показать кассиру после скана: что выдать и кому. Без названия бокса и
     * имени покупателя сотрудник видел бы только сумму и не мог сверить заказ.
     */
    public record PickupOrderResponse(
            UUID orderId,
            UUID partnerId,
            OrderStatus status,
            int quantity,
            BigDecimal totalAmount,
            Instant pickupWindowEnd,
            String orderNumber,
            Instant pickupWindowStart,
            String boxTitle,
            String boxImageUrl,
            java.util.List<OrderSummaryResponse.BoxLine> items,
            String customerName
    ) {
        public static PickupOrderResponse of(Order o) {
            return of(o, null, null);
        }

        public static PickupOrderResponse of(Order o, OrderSummaryResponse.BoxSnapshot box, String customerName) {
            return new PickupOrderResponse(
                    o.getId(), o.getPartnerId(), o.getStatus(),
                    o.getQuantity(), o.getTotalAmount(), o.getPickupWindowEnd(),
                    o.getId().toString().substring(0, 8).toUpperCase(),
                    o.getPickupWindowStart(),
                    box == null ? null : box.title(),
                    box == null ? null : box.imageUrl(),
                    box == null ? java.util.List.of() : box.items(),
                    customerName);
        }
    }

    public record ScanPickupRequest(@NotBlank String token) {}

    public record ScanPickupByCodeRequest(@NotBlank @Size(min = 4, max = 8) String code) {}

    public record ConfirmPickupRequest(@NotNull UUID orderId) {}

    /**
     * Ручная выдача заказа поддержкой. Тело необязательное (старые клиенты шлют
     * POST без тела). reasonCode: SCANNER_FAILED / CODE_DICTATED / OTHER; для OTHER
     * обязателен текст reason. Причина пишется в аудит и в историю статусов.
     */
    public record AdminCompleteRequest(
            @Size(max = 32)
            @Schema(allowableValues = {"SCANNER_FAILED", "CODE_DICTATED", "OTHER"},
                    description = "Почему выдали вручную. Не прислали — MANUAL")
            String reasonCode,
            @Size(max = 500)
            @Schema(description = "Пояснение; обязательно для OTHER")
            String reason
    ) {}

    /** Строка отчёта «Неявки»: no-show и поздние отмены по заведению за период. */
    public record NoShowPartnerRow(
            UUID partnerId,
            String partnerName,
            @Schema(description = "Заказы за период без неоплаченных (PENDING/EXPIRED)")
            long orders,
            long noShows,
            @Schema(description = "noShows / orders, 0..1")
            double noShowRate,
            @Schema(description = "Отмены покупателем впритык (CANCELLED_LATE)")
            long lateCancels,
            Instant lastNoShowAt
    ) {}

    /** Запись журнала изменений заказа (orders.audit_log). before/after — JSON как есть. */
    public record AdminAuditEntry(
            UUID id,
            UUID actorUserId,
            String actorName,
            String actorRole,
            String action,
            @com.fasterxml.jackson.annotation.JsonRawValue String before,
            @com.fasterxml.jackson.annotation.JsonRawValue String after,
            boolean success,
            Instant createdAt
    ) {}

    /**
     * Карточка заказа для поддержки: та же сводка плюс то, что покупателю
     * не показываем — кто купил, чем платил и полный код выдачи.
     */
    public record AdminOrderDetail(
            @com.fasterxml.jackson.annotation.JsonUnwrapped OrderSummaryResponse summary,
            UUID customerId,
            String paymentMethod,
            String orderCode,
            String orderNumber,
            String partnerName,
            String cancellationReasonCode,
            String cancellationComment
    ) {}

    /** Сводка заказа для экрана «Детали». Аггрегации (box/partner/payment) фронт тянет отдельно. */
    public record OrderSummaryResponse(
            UUID id,
            OrderStatus status,
            java.util.List<StatusPhase> statusHistory,
            UUID partnerId,
            UUID boxId,
            int quantity,
            BigDecimal totalAmount,
            BigDecimal partnerAmount,
            BigDecimal platformAmount,
            BigDecimal commissionRate,
            Instant pickupWindowStart,
            Instant pickupWindowEnd,
            String maskedOrderCode,           // активный код виден, для COMPLETED — "***"
            UUID paymentId,
            String locale,
            Instant createdAt,
            Instant completedAt,
            Instant cancelledAt,
            boolean canReorder,
            boolean canReview,
            /**
             * Что внутри бокса. Раньше в заказе был только boxId, и приложение
             * ходило за составом в /boxes/{id} — а та намеренно не отдаёт
             * распроданные боксы, поэтому у купленного бокса состава не было.
             */
            BoxSnapshot box
    ) {
        public record StatusPhase(OrderStatus status, Instant at) {}

        /** Название, фото и позиции бокса на экране заказа. */
        public record BoxSnapshot(String title, String imageUrl, String description,
                                  java.util.List<BoxLine> items) {}

        public record BoxLine(String name, int quantity) {}

        /** Та же сводка, но с составом бокса. */
        public OrderSummaryResponse withBox(BoxSnapshot snapshot) {
            return new OrderSummaryResponse(id, status, statusHistory, partnerId, boxId, quantity,
                    totalAmount, partnerAmount, platformAmount, commissionRate,
                    pickupWindowStart, pickupWindowEnd, maskedOrderCode, paymentId, locale,
                    createdAt, completedAt, cancelledAt, canReorder, canReview, snapshot);
        }

        public static OrderSummaryResponse from(kz.foodsave.orderservice.domain.Order o) {
            return build(o, legacyPhases(o));
        }

        /**
         * Сводка с таймлайном из order_status_history: CONFIRMED и READY — с
         * реальным временем перехода. История полная только у заказов, созданных
         * после появления таблицы (есть строка создания, from_status = null);
         * у старых — прежний best-effort по полям заказа.
         */
        public static OrderSummaryResponse from(kz.foodsave.orderservice.domain.Order o,
                                                java.util.List<kz.foodsave.orderservice.domain.OrderStatusHistory> history) {
            java.util.List<StatusPhase> phases = phasesFromHistory(o, history);
            return build(o, phases != null ? phases : legacyPhases(o));
        }

        /** null — истории недостаточно, нужен best-effort по полям заказа. */
        static java.util.List<StatusPhase> phasesFromHistory(
                kz.foodsave.orderservice.domain.Order o,
                java.util.List<kz.foodsave.orderservice.domain.OrderStatusHistory> history) {
            if (history == null || history.isEmpty()) return null;
            boolean complete = history.stream().anyMatch(h -> h.getFromStatus() == null);
            if (!complete) return null;
            java.util.List<StatusPhase> out = new java.util.ArrayList<>();
            out.add(new StatusPhase(OrderStatus.PENDING, o.getCreatedAt()));
            OrderStatus last = OrderStatus.PENDING;
            for (var h : history) {
                OrderStatus to;
                try {
                    to = OrderStatus.valueOf(h.getToStatus());
                } catch (RuntimeException e) {
                    continue;
                }
                if (to == last) continue;
                out.add(new StatusPhase(to, h.getOccurredAt()));
                last = to;
            }
            return out;
        }

        private static java.util.List<StatusPhase> legacyPhases(kz.foodsave.orderservice.domain.Order o) {
            java.util.List<StatusPhase> hist = new java.util.ArrayList<>();
            hist.add(new StatusPhase(OrderStatus.PENDING, o.getCreatedAt()));
            // CONFIRMED — нет отдельной отметки, используем updatedAt после PENDING (best-effort).
            if (o.getStatus() != OrderStatus.PENDING && o.getCancelledAt() == null) {
                hist.add(new StatusPhase(OrderStatus.CONFIRMED, o.getUpdatedAt()));
            }
            if (o.getCompletedAt() != null) {
                hist.add(new StatusPhase(OrderStatus.COMPLETED, o.getCompletedAt()));
            }
            if (o.getCancelledAt() != null) {
                // Точный статус, а не всегда общий CANCELLED — покупателю видно,
                // что именно случилось: он отменил, не пришёл, или отменило заведение.
                hist.add(new StatusPhase(o.getStatus(), o.getCancelledAt()));
            }
            return hist;
        }

        private static OrderSummaryResponse build(kz.foodsave.orderservice.domain.Order o,
                                                  java.util.List<StatusPhase> hist) {
            String code = (o.getStatus() == OrderStatus.CONFIRMED || o.getStatus() == OrderStatus.READY)
                    ? o.getOrderCode() : "***";
            boolean canReorder = o.getStatus() == OrderStatus.COMPLETED;
            boolean canReview  = o.getStatus() == OrderStatus.COMPLETED && !o.isReviewed();
            return new OrderSummaryResponse(
                    o.getId(), o.getStatus(), hist,
                    o.getPartnerId(), o.getBoxId(), o.getQuantity(),
                    o.getTotalAmount(), o.getPartnerAmount(), o.getPlatformAmount(),
                    o.getCommissionRate(),
                    o.getPickupWindowStart(), o.getPickupWindowEnd(),
                    code, o.getPaymentId(), o.getLocale(),
                    o.getCreatedAt(), o.getCompletedAt(), o.getCancelledAt(),
                    canReorder, canReview, null);
        }
    }

    /** Контакты покупателя для партнёрской карточки заказа. Имени в профиле нет — только контакты. */
    public record CustomerContact(UUID id, String foodsaveId, String phone, String email) {}

    /**
     * Карточка заказа для заведения: то же, что в сводке покупателя, плюс контакты клиента
     * и незамаскированный код выдачи — сотруднику он нужен, чтобы отдать заказ.
     */
    public record PartnerOrderDetailResponse(
            OrderSummaryResponse order,
            CustomerContact customer,
            String orderCode,
            Instant orderCodeExpiresAt
    ) {}

    /**
     * Строка таблицы заказов в кабинете заведения. К самому заказу добавлены
     * подписи, которых в нём нет: как зовут покупателя и что он купил.
     * Без них таблица показывает голые uuid, а ради двух строк текста клиент
     * иначе делает по два дополнительных запроса на строку.
     */
    public record PartnerOrderRow(
            UUID id,
            UUID customerId,
            UUID boxId,
            String customerName,
            String customerPhone,
            String boxTitle,
            int quantity,
            BigDecimal totalAmount,
            BigDecimal partnerAmount,
            OrderStatus status,
            Instant pickupWindowStart,
            Instant pickupWindowEnd,
            UUID paymentId,
            Instant createdAt,
            /** Фото бокса для карточки в списке заказов заведения. */
            String boxImageUrl
    ) {}

    public record OrderResponse(
            UUID id,
            UUID customerId,
            UUID partnerId,
            UUID boxId,
            int quantity,
            BigDecimal totalAmount,
            BigDecimal partnerAmount,
            BigDecimal platformAmount,
            BigDecimal commissionRate,
            OrderStatus status,
            Instant pickupWindowStart,
            Instant pickupWindowEnd,
            String locale,
            Instant createdAt,
            UUID paymentId,
            @Schema(description = "Способ оплаты заказа: CASH для наличных при выдаче")
            String paymentMethod,
            @Schema(description = "Куда вести покупателя платить. Заполнено только в ответе "
                    + "на создание заказа; заказ подтвердится после оплаты.",
                    example = "https://customer.freedompay.kz/pay.html?customer=...")
            String paymentUrl,
            @Schema(description = "Короткий номер для экрана и поддержки: первые 8 символов id", example = "1C8F8746")
            String orderNumber,
            @Schema(description = "Название бокса — чтобы список заказов не был списком uuid")
            String boxTitle,
            @Schema(description = "Фото бокса для карточки заказа")
            String boxImageUrl,
            String partnerName,
            @Schema(description = "Можно ли сейчас отменить заказ — тогда показываем кнопку «Отменить»")
            boolean canCancel,
            @Schema(description = "Есть ли у заказа код/QR — у оплаченного и у выданного есть, у неоплаченного и отменённого нет")
            boolean hasPickupCode,
            Instant completedAt,
            Instant cancelledAt,
            @Schema(description = "Можно ли оставить отзыв к заказу")
            boolean canReview,
            @Schema(description = "Оставлен ли уже отзыв")
            boolean reviewed,
            @Schema(description = "Причина отмены: CHANGED_MIND / TOO_FAR / CANT_MAKE_IT / EXPECTED_DELIVERY / WRONG_BRANCH / WRONG_ITEM / ACCIDENTAL / OTHER; либо stock_out / sold_offline / closing / price_wrong / customer_request / other от заведения")
            String cancellationReasonCode,
            @Schema(description = "Комментарий к причине «Другое»")
            String cancellationComment
    ) {
        public static OrderResponse from(Order o) {
            return from(o, null);
        }

        public static OrderResponse from(Order o, String paymentUrl) {
            return from(o, paymentUrl, null, null, null);
        }

        public static OrderResponse from(Order o, String paymentUrl,
                                         String boxTitle, String boxImageUrl, String partnerName) {
            return new OrderResponse(
                    o.getId(), o.getCustomerId(), o.getPartnerId(), o.getBoxId(),
                    o.getQuantity(),
                    o.getTotalAmount(), o.getPartnerAmount(), o.getPlatformAmount(),
                    o.getCommissionRate(), o.getStatus(),
                    o.getPickupWindowStart(), o.getPickupWindowEnd(),
                    o.getLocale(), o.getCreatedAt(),
                    o.getPaymentId(), o.getPaymentMethod(), paymentUrl,
                    o.getId().toString().substring(0, 8).toUpperCase(),
                    boxTitle, boxImageUrl, partnerName,
                    o.canBeCancelledByCustomer(java.time.Instant.now()),
                    o.isActiveForCode() || (o.getStatus() == OrderStatus.COMPLETED && o.getOrderCode() != null),
                    o.getCompletedAt(), o.getCancelledAt(),
                    o.getStatus() == OrderStatus.COMPLETED && !o.isReviewed(),
                    o.isReviewed(),
                    o.getCancellationReasonCode(), o.getCancellationComment()
            );
        }
    }
}
