package kz.foodsave.paymentservice.domain;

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
@Table(name = "payments", schema = "payments")
public class Payment {

    public enum Status { PENDING, REDIRECT, SUCCESS, FAILED, REFUNDED, EXPIRED }

    /** Способ оплаты. WALLET-методы пробрасывают токен с устройства в Paylink. CASH — наличные при получении. */
    public enum PaymentMethod { CARD, SAVED_CARD, GOOGLE_PAY, APPLE_PAY, CASH }

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "partner_id", nullable = false)
    private UUID partnerId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency = "KZT";

    @Column(name = "partner_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal partnerAmount;

    /**
     * Сколько удержал эквайер: {@code pg_amount - pg_net_amount}.
     *
     * <p>Долю партнёра не уменьшает — эквайринг платит платформа. Нужна,
     * чтобы собственная маржа в отчётах не была завышена на размер комиссии.
     * {@code null} — провайдер сумму не прислал.</p>
     */
    @Column(name = "provider_fee", precision = 12, scale = 2)
    private BigDecimal providerFee;

    @Column(name = "platform_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal platformAmount;

    @Column(name = "commission_rate", nullable = false, precision = 5, scale = 2)
    private BigDecimal commissionRate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Status status = Status.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 16)
    private PaymentMethod paymentMethod = PaymentMethod.CARD;

    @Column(nullable = false, length = 32)
    private String gateway = "freedompay";

    @Column(name = "gateway_transaction_id", length = 128)
    private String gatewayTransactionId;

    @Column(name = "gateway_tracking_id", length = 128)
    private String gatewayTrackingId;

    @Column(name = "redirect_url", length = 1024)
    private String redirectUrl;

    @Column(name = "failure_code", length = 64)
    private String failureCode;

    @Column(name = "failure_message", length = 500)
    private String failureMessage;

    @Column(name = "initiated_at", nullable = false, updatable = false)
    private Instant initiatedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "refunded_at")
    private Instant refundedAt;

    protected Payment() {}

    public Payment(UUID orderId, UUID customerId, UUID partnerId,
                   BigDecimal amount, BigDecimal partnerAmount, BigDecimal platformAmount,
                   BigDecimal commissionRate, String currency) {
        this.id = UUID.randomUUID();
        this.orderId = orderId;
        this.customerId = customerId;
        this.partnerId = partnerId;
        this.amount = amount;
        this.partnerAmount = partnerAmount;
        this.platformAmount = platformAmount;
        this.commissionRate = commissionRate;
        if (currency != null) this.currency = currency;
        this.gatewayTrackingId = this.id.toString();
        this.initiatedAt = Instant.now();
    }

    public void onGatewayRedirect(String gatewayTransactionId, String redirectUrl) {
        this.gatewayTransactionId = gatewayTransactionId;
        this.redirectUrl = redirectUrl;
        this.status = Status.REDIRECT;
    }

    public void markSuccess(String gatewayTxId) {
        if (gatewayTxId != null) this.gatewayTransactionId = gatewayTxId;
        this.status = Status.SUCCESS;
        this.completedAt = Instant.now();
    }

    public void markFailed(String code, String message) {
        this.status = Status.FAILED;
        this.failureCode = code;
        this.failureMessage = message;
        this.completedAt = Instant.now();
    }

    /** Отмена ошибочного «возврата» наличного заказа: заказ всё-таки выдан. */
    public void reinstate() {
        this.status = Status.SUCCESS;
        this.refundedAt = null;
    }

    public void markRefunded() {
        this.status = Status.REFUNDED;
        this.refundedAt = Instant.now();
    }

    public void setPaymentMethod(PaymentMethod m) {
        if (m != null) this.paymentMethod = m;
    }

    /** Имя активного платёжного провайдера ({@code freedompay} / {@code paylink}). */
    public void setGateway(String gateway) {
        if (gateway != null && !gateway.isBlank()) this.gateway = gateway;
    }

    public boolean isTerminal() {
        return status == Status.SUCCESS || status == Status.FAILED
                || status == Status.REFUNDED || status == Status.EXPIRED;
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public UUID getCustomerId() { return customerId; }
    public UUID getPartnerId() { return partnerId; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getPartnerAmount() { return partnerAmount; }
    public BigDecimal getProviderFee() { return providerFee; }
    public void setProviderFee(BigDecimal providerFee) { this.providerFee = providerFee; }
    public BigDecimal getPlatformAmount() { return platformAmount; }
    public BigDecimal getCommissionRate() { return commissionRate; }
    public String getCurrency() { return currency; }
    public Status getStatus() { return status; }
    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public String getGateway() { return gateway; }
    public String getGatewayTransactionId() { return gatewayTransactionId; }
    public String getGatewayTrackingId() { return gatewayTrackingId; }
    public String getRedirectUrl() { return redirectUrl; }
    public Instant getInitiatedAt() { return initiatedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
