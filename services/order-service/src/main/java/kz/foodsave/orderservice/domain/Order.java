package kz.foodsave.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "orders", schema = "orders")
public class Order {

    @Id
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(name = "box_id", nullable = false)
    private UUID boxId;

    @Column(nullable = false)
    private int quantity = 1;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "partner_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal partnerAmount;

    @Column(name = "platform_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal platformAmount;

    @Column(name = "commission_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal commissionRate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private OrderStatus status = OrderStatus.PENDING;

    @Column(name = "order_code", length = 8)
    private String orderCode;

    @Column(name = "order_code_hash", length = 64)
    private String orderCodeHash;

    @Column(name = "order_code_expires_at")
    private Instant orderCodeExpiresAt;

    @Column(name = "pickup_window_start", nullable = false)
    private Instant pickupWindowStart;

    @Column(name = "pickup_window_end", nullable = false)
    private Instant pickupWindowEnd;

    @Column(name = "pickup_token_version", nullable = false)
    private int pickupTokenVersion = 1;

    @Column(name = "payment_id")
    private UUID paymentId;

    /** CARD / SAVED_CARD / GOOGLE_PAY / APPLE_PAY / CASH — как платили за этот заказ. */
    @Column(name = "payment_method", length = 16)
    private String paymentMethod;

    /** Groups all order rows created by one user checkout attempt. */
    @Column(name = "checkout_id", length = 64)
    private String checkoutId;

    /** Нормализованная причина отмены от покупателя или заведения для саппорта и аналитики. */
    @Column(name = "cancellation_reason_code", length = 24)
    private String cancellationReasonCode;

    @Column(name = "cancellation_comment", length = 500)
    private String cancellationComment;

    @Column(nullable = false, length = 5)
    private String locale = "ru";

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "reviewed", nullable = false)
    private boolean reviewed = false;

    protected Order() {}

    public Order(UUID customerId, UUID partnerId, UUID boxId, int quantity,
                 BigDecimal totalAmount, BigDecimal partnerAmount, BigDecimal platformAmount,
                 BigDecimal commissionRate, Instant pickupStart, Instant pickupEnd, String locale) {
        this.id = UUID.randomUUID();
        this.customerId = customerId;
        this.partnerId = partnerId;
        this.boxId = boxId;
        this.quantity = Math.max(1, quantity);
        this.totalAmount = totalAmount;
        this.partnerAmount = partnerAmount;
        this.platformAmount = platformAmount;
        this.commissionRate = commissionRate;
        this.pickupWindowStart = pickupStart;
        this.pickupWindowEnd = pickupEnd;
        if (locale != null) this.locale = locale;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public void confirm(String orderCode, String orderCodeHash, Instant codeExpiresAt) {
        this.status = OrderStatus.CONFIRMED;
        this.orderCode = orderCode;
        this.orderCodeHash = orderCodeHash;
        this.orderCodeExpiresAt = codeExpiresAt;
        touch();
    }

    public void markReady() {
        this.status = OrderStatus.READY;
        touch();
    }

    public void complete() {
        this.status = OrderStatus.COMPLETED;
        this.completedAt = Instant.now();
        // Код оставляем: покупатель открывает выданный заказ и видит тот же
        // код с пометкой «выдан». Повторно по нему ничего не выдать — поиск
        // по коду и скан QR смотрят только CONFIRMED/READY.
        touch();
    }

    public void cancel(OrderStatus reason) {
        this.status = reason;
        this.cancelledAt = Instant.now();
        this.orderCode = null;
        touch();
    }

    /**
     * Отмена покупателем: заранее или впритык к выдаче — от этого зависит,
     * успеет ли заведение продать бокс кому-то ещё, а значит и штраф в Trust Score.
     * Час до начала окна выдачи — тот же порог, что в advisory doc CTO.
     */
    public void cancelByCustomer(Instant now) {
        cancelByCustomer(now, null, null);
    }

    public void cancelByCustomer(Instant now, String reasonCode, String comment) {
        boolean early = pickupWindowStart == null || now.isBefore(pickupWindowStart.minus(java.time.Duration.ofMinutes(60)));
        this.cancellationReasonCode = reasonCode;
        this.cancellationComment = comment;
        cancel(early ? OrderStatus.CANCELLED_EARLY : OrderStatus.CANCELLED_LATE);
    }

    /** Причина отмены заведением сохраняется так же, как причина покупателя. */
    public void cancelByPartner(String reasonCode) {
        this.cancellationReasonCode = reasonCode;
        this.cancellationComment = null;
        cancel(OrderStatus.PARTNER_CANCELLED);
    }

    /** Код причины, которым помечается отмена администратором платформы. */
    public static final String ADMIN_CANCEL_REASON = "ADMIN_CANCELLED";

    /**
     * Отмена администратором платформы. Статус тот же, что у отмены заведением:
     * покупатель не виноват (Trust Score не трогаем), а старый бэкенд и
     * аналитика уже знают этот статус. Отличить админскую отмену можно по
     * коду причины {@link #ADMIN_CANCEL_REASON} и по actor_type=ADMIN в истории.
     */
    public void cancelByAdmin(String comment) {
        this.cancellationReasonCode = ADMIN_CANCEL_REASON;
        this.cancellationComment = comment;
        cancel(OrderStatus.PARTNER_CANCELLED);
    }

    public String getCancellationReasonCode() { return cancellationReasonCode; }
    public String getCancellationComment() { return cancellationComment; }

    /** Окно выдачи прошло, а покупатель не пришёл и не отменил — самое дорогое для Trust Score. */
    public void markNoShow() {
        this.status = OrderStatus.NO_SHOW;
        this.cancelledAt = Instant.now();
        this.orderCode = null;
        touch();
    }

    /**
     * Покупатель может отменить заказ, пока его не собрали и не выдали:
     * неоплаченный — всегда, оплаченный — до конца окна выдачи.
     * Собранный заведением (READY) уже не отменить — еду приготовили.
     */
    public boolean canBeCancelledByCustomer(Instant now) {
        return switch (status) {
            case PENDING -> true;
            case CONFIRMED -> pickupWindowEnd == null || now.isBefore(pickupWindowEnd);
            default -> false;
        };
    }

    public boolean isActiveForCode() {
        return status == OrderStatus.CONFIRMED || status == OrderStatus.READY;
    }

    /** Инвалидирует все ранее выданные QR-токены этого заказа. */
    public void bumpPickupTokenVersion() {
        this.pickupTokenVersion++;
        touch();
    }

    public UUID getId() { return id; }
    public UUID getCustomerId() { return customerId; }
    public UUID getPartnerId() { return partnerId; }
    public UUID getBoxId() { return boxId; }
    public int getQuantity() { return quantity; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public BigDecimal getPartnerAmount() { return partnerAmount; }
    public BigDecimal getPlatformAmount() { return platformAmount; }
    public BigDecimal getCommissionRate() { return commissionRate; }
    public OrderStatus getStatus() { return status; }
    public String getOrderCode() { return orderCode; }
    public String getOrderCodeHash() { return orderCodeHash; }
    public Instant getOrderCodeExpiresAt() { return orderCodeExpiresAt; }
    public int getPickupTokenVersion() { return pickupTokenVersion; }
    public Instant getPickupWindowStart() { return pickupWindowStart; }
    public Instant getPickupWindowEnd() { return pickupWindowEnd; }
    public UUID getPaymentId() { return paymentId; }
    public String getCheckoutId() { return checkoutId; }
    public void setCheckoutId(String checkoutId) {
        this.checkoutId = checkoutId == null || checkoutId.isBlank() ? null : checkoutId;
        touch();
    }
    public void setPaymentId(UUID paymentId) { this.paymentId = paymentId; touch(); }

    public String getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(String paymentMethod) { this.paymentMethod = paymentMethod; touch(); }

    /** Наличные при получении: возврата на карту по такому заказу быть не может. */
    public boolean isCash() { return "CASH".equalsIgnoreCase(paymentMethod); }
    public String getLocale() { return locale; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public Instant getCancelledAt() { return cancelledAt; }
    public boolean isReviewed() { return reviewed; }
    public void markReviewed() { this.reviewed = true; touch(); }
}
