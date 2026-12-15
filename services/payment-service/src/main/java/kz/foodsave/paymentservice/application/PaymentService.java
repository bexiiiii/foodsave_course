package kz.foodsave.paymentservice.application;

import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.PayoutAccount;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.paymentservice.domain.WebhookEvent;
import kz.foodsave.paymentservice.gateway.FreedomPayGateway;
import kz.foodsave.paymentservice.gateway.PaymentGateway;
import kz.foodsave.paymentservice.grpc.PaymentGrpcClients;
import kz.foodsave.proto.commission.CalculateRequest;
import kz.foodsave.proto.commission.CommissionResponse;
import kz.foodsave.shared.domain.event.payment.PaymentCompletedEvent;
import kz.foodsave.shared.domain.event.payment.PaymentFailedEvent;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);
    private static final BigDecimal CENTS = new BigDecimal("100");

    private final Repos.PaymentRepo payments;
    private final Repos.PayoutAccountRepo payoutAccounts;
    private final Repos.WebhookEventRepo webhookEvents;
    private final LedgerService ledger;
    private final PaymentGateway gateway;
    private final PaymentGrpcClients grpc;
    private final EventPublisher events;
    private final SavedCardService savedCards;
    private final String returnUrlBase;
    private final String notificationUrlBase;

    @Value("${foodsave.payment.cash-only:true}")
    private boolean cashOnly;

    public PaymentService(Repos.PaymentRepo payments,
                          Repos.PayoutAccountRepo payoutAccounts,
                          Repos.WebhookEventRepo webhookEvents,
                          LedgerService ledger,
                          PaymentGateway gateway,
                          PaymentGrpcClients grpc,
                          EventPublisher events,
                          SavedCardService savedCards,
                          @Value("${foodsave.payment.return-url-base}") String returnUrlBase,
                          @Value("${foodsave.payment.notification-url-base}") String notificationUrlBase) {
        this.payments = payments;
        this.payoutAccounts = payoutAccounts;
        this.webhookEvents = webhookEvents;
        this.ledger = ledger;
        this.gateway = gateway;
        this.grpc = grpc;
        this.savedCards = savedCards;
        this.events = events;
        this.returnUrlBase = returnUrlBase;
        this.notificationUrlBase = notificationUrlBase;
    }

    /**
     * Инициация платежа из order-service.
     *
     * Идемпотентность по orderId: если payment уже SUCCESS/REDIRECT — возвращаем существующий.
     */
    @Transactional
    public InitiateOutcome initiate(InitiateInput in) {
        Payment.PaymentMethod requestedMethod = in.paymentMethod() == null
                ? Payment.PaymentMethod.CASH : in.paymentMethod();
        if (cashOnly && requestedMethod != Payment.PaymentMethod.CASH) {
            throw new FoodSaveException("PAYMENT_METHOD_UNAVAILABLE",
                    "Only cash payment is available at the moment");
        }
        // 1. Дедуп по order_id — если уже есть terminal payment
        List<Payment> existing = payments.findByOrderIdOrderByInitiatedAtDesc(in.orderId());
        for (Payment p : existing) {
            if (p.getStatus() == Payment.Status.SUCCESS || p.getStatus() == Payment.Status.REDIRECT) {
                return new InitiateOutcome(p, false);
            }
        }

        // 2. Calculate commission
        long amountCents = in.amount().multiply(CENTS).longValueExact();
        CommissionResponse comm = grpc.commission().withDeadlineAfter(3, TimeUnit.SECONDS)
                .calculateCommission(CalculateRequest.newBuilder()
                        .setPartnerId(in.partnerId().toString())
                        .setOrderAmountCents(amountCents)
                        .build());
        BigDecimal partnerAmt = new BigDecimal(comm.getPartnerAmountCents()).divide(CENTS, 2, RoundingMode.HALF_UP);
        BigDecimal platformAmt = new BigDecimal(comm.getPlatformAmountCents()).divide(CENTS, 2, RoundingMode.HALF_UP);
        BigDecimal rate = BigDecimal.valueOf(comm.getRateApplied()).setScale(2, RoundingMode.HALF_UP);

        // 3. Persist payment as PENDING
        Payment payment = new Payment(in.orderId(), in.customerId(), in.partnerId(),
                in.amount(), partnerAmt, platformAmt, rate, "KZT");
        Payment.PaymentMethod method = requestedMethod;
        payment.setPaymentMethod(method);

        // 3a. Оплата наличными: не требует обращения к эквайеру.
        // Платёж сразу SUCCESS, событие уходит в RabbitMQ для подтверждения заказа в order-service.
        if (method == Payment.PaymentMethod.CASH) {
            payment.setGateway("cash");
            // tx id обязан быть уникальным в рамках gateway (uq_payments_gateway_tx),
            // поэтому привязываем его к заказу, а не к константе "cash".
            payment.markSuccess("cash:" + payment.getOrderId());
            payments.save(payment);
            // Наличные забирает заведение, комиссия остаётся его долгом перед платформой.
            ledger.debitCashCommission(payment);
            publishCompleted(payment);
            log.info("payment {} SUCCESS (CASH) for order {}", payment.getId(), payment.getOrderId());
            return new InitiateOutcome(payment, true);
        }

        payment.setGateway(gateway.name());
        payments.save(payment);

        // 3b. Wallet passthrough — токен Google/Apple Pay с устройства
        PaymentGateway.WalletPayment wallet = null;
        if (method == Payment.PaymentMethod.GOOGLE_PAY) {
            requireWalletToken(in.walletToken());
            wallet = new PaymentGateway.WalletPayment("google_pay", in.walletToken());
        } else if (method == Payment.PaymentMethod.APPLE_PAY) {
            requireWalletToken(in.walletToken());
            wallet = new PaymentGateway.WalletPayment("apple_pay", in.walletToken());
        }

        // 4. Build split (если провайдер его поддерживает): partner + platform
        List<PaymentGateway.SplitRecipient> split = new ArrayList<>();
        String partnerTaxId = resolvePartnerTaxId(in.partnerId());
        if (partnerTaxId != null && !partnerTaxId.isBlank()) {
            split.add(new PaymentGateway.SplitRecipient(partnerTaxId, partnerAmt, null));
            split.add(new PaymentGateway.SplitRecipient(gateway.platformTaxId(), platformAmt, "FoodSave"));
        }
        // Если у партнёра ещё нет verified payout_account — split НЕ применяем,
        // вся сумма попадает на счёт FoodSave, а partner_amount учитывается в нашем ledger.
        // Это нормально: оплата принимается, payouts ждут пока owner добавит реквизиты.

        PaymentGateway.InitiateResult res = gateway.initiate(new PaymentGateway.InitiateRequest(
                payment.getId(),
                in.amount(),
                "KZT",
                "Order " + in.orderId(),
                in.customerEmail(),
                in.customerIp(),
                returnUrlBase + "?payment=" + payment.getId(),
                notificationUrlBase + "/" + gateway.name(),
                split,
                wallet,
                false,
                in.saveCard()
        ));

        if (!res.success()) {
            payment.markFailed(res.errorCode(), res.errorMessage());
            payments.save(payment);
            publishFailed(payment, res.errorMessage());
            throw new FoodSaveException("PAYMENT_INITIATE_FAILED", res.errorMessage());
        }
        payment.onGatewayRedirect(res.gatewayTransactionId(), res.redirectUrl());
        payments.save(payment);
        return new InitiateOutcome(payment, true);
    }

    /** Public checkout should only render methods that the server accepts. */
    public List<Payment.PaymentMethod> availableMethods() {
        return cashOnly ? List.of(Payment.PaymentMethod.CASH)
                : List.of(Payment.PaymentMethod.values());
    }

    /**
     * Тело ответа на callback провайдера. FreedomPay ждёт подписанный XML,
     * иначе считает нотификацию недоставленной и повторяет её.
     */
    public String webhookAck(String description) {
        return gateway instanceof FreedomPayGateway fp ? fp.webhookAck(description) : "ok";
    }

    /**
     * Обработка webhook от gateway. Идемпотентна через UNIQUE (gateway, external_event_id).
     */
    @Transactional
    public void handleWebhook(String gatewayName, String rawBody, String signatureHeader, byte[] rawBodyBytes) {
        // 1. Signature
        if (!gateway.verifyWebhookSignature(rawBodyBytes, signatureHeader)) {
            throw new FoodSaveException("WEBHOOK_BAD_SIGNATURE", "Webhook signature verification failed");
        }
        // 2. Parse
        PaymentGateway.WebhookEvent ev = gateway.parseWebhook(rawBody);
        if (ev == null) {
            log.warn("webhook parse returned null");
            return;
        }
        // 3. Dedup
        if (webhookEvents.findByGatewayAndExternalEventId(gatewayName, ev.externalEventId()).isPresent()) {
            log.info("webhook duplicate ignored: {}", ev.externalEventId());
            return;
        }
        WebhookEvent stored = webhookEvents.save(new WebhookEvent(gatewayName, ev.externalEventId(), rawBody));

        // 4. Find payment by tracking_id (наш UUID)
        Payment payment;
        try {
            payment = payments.findById(UUID.fromString(ev.trackingId()))
                    .orElse(null);
        } catch (IllegalArgumentException e) {
            payment = null;
        }
        if (payment == null) {
            log.warn("webhook for unknown tracking_id={}", ev.trackingId());
            stored.markProcessed();
            return;
        }
        if (payment.isTerminal()) {
            log.info("payment {} already terminal, webhook applied as idempotent no-op", payment.getId());
            stored.markProcessed();
            return;
        }

        String status = ev.status() == null ? "" : ev.status().toLowerCase();
        if ("successful".equals(status) || "success".equals(status)) {
            // Подпись не гарантирует, что оплачена именно наша сумма: сверяем. При расхождении
            // не зачисляем — платёж остаётся неоплаченным и уходит на ручную проверку.
            if (ev.amount() != null && ev.amount().signum() > 0 && payment.getAmount() != null
                    && ev.amount().compareTo(payment.getAmount()) != 0) {
                log.error("payment {} AMOUNT_MISMATCH: provider paid {} but payment is {} — not credited",
                        payment.getId(), ev.amount(), payment.getAmount());
                stored.markProcessed();
                return;
            }
            payment.markSuccess(ev.gatewayTransactionId());
            // Комиссию эквайера записываем, но из доли партнёра не вычитаем:
            // ставку выбирает платформа, значит её и платит. Без этой записи
            // собственная маржа в отчётах завышена на размер комиссии.
            if (ev.netAmount() != null && payment.getAmount() != null) {
                BigDecimal fee = payment.getAmount().subtract(ev.netAmount());
                if (fee.signum() > 0) payment.setProviderFee(fee);
            }
            payments.save(payment);
            ledger.creditOrderPayment(payment);
            rememberCard(payment, ev.cardToken());
            publishCompleted(payment);
            log.info("payment {} SUCCESS, ledger CREDIT for partner {}",
                    payment.getId(), payment.getPartnerId());
        } else if ("failed".equals(status) || "expired".equals(status)) {
            payment.markFailed(ev.errorCode(), ev.errorMessage());
            payments.save(payment);
            publishFailed(payment, ev.errorMessage());
            log.info("payment {} FAILED: {}", payment.getId(), ev.errorMessage());
        } else {
            log.info("webhook status '{}' for payment {} — not terminal, ignored", status, payment.getId());
        }
        stored.markProcessed();
    }

    /**
     * Досматривает платежи, по которым провайдер не прислал вебхук.
     *
     * <p>Вебхук — не гарантия доставки: он может не дойти, прийти с опозданием
     * или вовсе не отправляться, пока адрес не прописан в кабинете мерчанта.
     * Без этого оплаченный заказ навсегда остаётся в PENDING, а покупатель
     * видит «оплата не прошла» при списанных деньгах.</p>
     *
     * @return сколько платежей удалось довести до конечного статуса
     */
    @Transactional
    public int reconcilePending(java.time.Duration minAge, java.time.Duration maxAge) {
        java.time.Instant now = java.time.Instant.now();
        List<Payment> stuck = payments.findByStatusAndInitiatedAtBetween(
                Payment.Status.REDIRECT, now.minus(maxAge), now.minus(minAge));
        if (!stuck.isEmpty()) {
            log.info("reconciliation: {} payment(s) without a webhook verdict", stuck.size());
        }
        int resolved = 0;
        for (Payment payment : stuck) {
            PaymentGateway.StatusResult result = gateway.status(payment.getGatewayTransactionId());
            if (!result.known()) continue;

            if (result.paid()) {
                payment.markSuccess(payment.getGatewayTransactionId());
                payments.save(payment);
                ledger.creditOrderPayment(payment);
                publishCompleted(payment);
                resolved++;
                log.info("payment {} resolved as SUCCESS by polling (no webhook arrived)", payment.getId());
            } else if (result.failed()) {
                payment.markFailed(result.code(), result.message());
                payments.save(payment);
                publishFailed(payment, result.message());
                resolved++;
                log.info("payment {} resolved as FAILED by polling: {}", payment.getId(), result.message());
            }
        }
        return resolved;
    }

    /**
     * Кладёт карту в список сохранённых, если провайдер прислал её токен.
     *
     * <p>Токен приходит только вместе с успешной оплатой и только если её
     * начинали с «запомнить карту» — отдельной привязки у FreedomPay нет.
     * Поэтому карта и появляется после первого платежа, а не до него.</p>
     *
     * <p>Ошибка сохранения не должна отменять оплату: деньги уже списаны,
     * заказ подтверждён, а карта — удобство.</p>
     */
    private void rememberCard(Payment payment, PaymentGateway.CardToken token) {
        if (token == null || payment.getCustomerId() == null) return;
        try {
            savedCards.save(payment.getCustomerId(), gateway.name(), token.token(),
                    token.brand(), token.last4(), null,
                    token.expMonth(), token.expYear(), token.holder(), null);
        } catch (RuntimeException e) {
            log.warn("cannot remember card for payment {}: {}", payment.getId(), e.getMessage());
        }
    }

    /**
     * Наличный заказ закрыли «возвратом» (не выдан / отменён), а его на самом деле
     * забрали: платёж снова SUCCESS, снятая комиссия возвращается в долг заведения.
     * Повтор безопасен — уже SUCCESS просто возвращается. Карту не трогаем: деньги
     * по ней могли уйти покупателю, вернуть их обратно нельзя.
     */
    @Transactional
    public void reinstateCash(UUID paymentId, String reason) {
        Payment p = payments.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new NotFoundException("Payment", paymentId.toString()));
        if (p.getStatus() == Payment.Status.SUCCESS) return;
        boolean cash = p.getPaymentMethod() == Payment.PaymentMethod.CASH || "cash".equalsIgnoreCase(p.getGateway());
        if (!cash || p.getStatus() != Payment.Status.REFUNDED) {
            throw new ConflictException("Only a refunded cash payment can be reinstated, status " + p.getStatus());
        }
        BigDecimal restored = ledger.restoreCashCommission(p);
        p.reinstate();
        payments.save(p);
        log.info("cash payment {} reinstated, commission {} charged again: {}", p.getId(), restored, reason);
    }

    /**
     * Refund — частичный или полный.
     */
    @Transactional
    public RefundOutcome refund(UUID paymentId, BigDecimal amount, String reason) {
        // Отмену покупателем, отмену партнёром и refund.approved обрабатывают разные потоки;
        // без блокировки два возврата одного платежа оба видели SUCCESS и оба звали шлюз.
        Payment p = payments.findByIdForUpdate(paymentId)
                .orElseThrow(() -> new NotFoundException("Payment", paymentId.toString()));
        if (p.getStatus() == Payment.Status.REFUNDED) {
            // Повтор возврата того же платежа (до этой правки — ConflictException: частичных
            // повторных возвратов система не поддерживает, любой возврат закрывает платёж).
            // Отдаём явную метку, чтобы вызывающий отличал «уже возвращено» от «вернули сейчас»,
            // и не бросаем — иначе слушатели событий уходят в повторы.
            log.info("refund for payment {} skipped: already refunded", p.getId());
            return new RefundOutcome(p.getId(), ALREADY_REFUNDED, BigDecimal.ZERO);
        }
        if (p.getStatus() != Payment.Status.SUCCESS) {
            throw new ConflictException("Cannot refund payment in status " + p.getStatus());
        }
        if (amount.compareTo(p.getAmount()) > 0) {
            throw new ConflictException("Refund amount exceeds payment amount");
        }

        // Оплата наличными: физические деньги у покупателя/партнёра, банковский шлюз не вызываем.
        if (p.getPaymentMethod() == Payment.PaymentMethod.CASH || "cash".equalsIgnoreCase(p.getGateway())) {
            // Комиссия по наличному заказу была записана долгом — возвращаем её обратно
            // пропорционально сумме возврата, иначе заведение платит за несостоявшийся заказ.
            BigDecimal commissionPart = p.getPlatformAmount() == null || p.getAmount() == null
                    || p.getAmount().signum() == 0
                    ? BigDecimal.ZERO
                    : amount.multiply(p.getPlatformAmount()).divide(p.getAmount(), 2, RoundingMode.HALF_UP);
            ledger.reverseCashCommission(p, commissionPart);
            p.markRefunded();
            payments.save(p);
            log.info("refund for payment {} closed locally (CASH), commission {} reversed",
                    p.getId(), commissionPart);
            return new RefundOutcome(p.getId(), "cash", BigDecimal.ZERO);
        }

        PaymentGateway.RefundResult res = gateway.refund(p.getGatewayTransactionId(), amount, reason);
        if (!res.success()) {
            // Провайдер возврат не принял. Если он же отвечает, что деньги по
            // платежу не списаны (платёж не завершён, отклонён или уже отменён),
            // возвращать нечего — закрываем возврат у себя. Иначе заказ с
            // «оплатой», которой у провайдера нет, нельзя было бы отменить никогда.
            PaymentGateway.StatusResult st = gateway.status(p.getGatewayTransactionId());
            if (!(st.known() && !st.paid())) {
                throw new FoodSaveException("REFUND_FAILED", res.errorMessage());
            }
            log.warn("refund for payment {}: provider holds no money ({}), closing locally",
                    p.getId(), st.code());
            res = new PaymentGateway.RefundResult(true, null, null);
        }
        // Списываем с ledger только partner-portion (платформа возвращает свою долю по факту)
        BigDecimal partnerRefund = amount
                .multiply(p.getPartnerAmount())
                .divide(p.getAmount(), 2, RoundingMode.HALF_UP);
        ledger.debitRefund(p, partnerRefund);
        p.markRefunded();
        payments.save(p);
        return new RefundOutcome(p.getId(), res.gatewayRefundId(), partnerRefund);
    }

    @Transactional(readOnly = true)
    public Payment byId(UUID id) {
        return payments.findById(id)
                .orElseThrow(() -> new NotFoundException("Payment", id.toString()));
    }

    // ────────────────────────── helpers ──────────────────────────

    private static void requireWalletToken(String token) {
        if (token == null || token.isBlank()) {
            throw new FoodSaveException("WALLET_TOKEN_REQUIRED",
                    "walletToken is required for Google Pay / Apple Pay");
        }
    }

    private String resolvePartnerTaxId(UUID partnerId) {
        return payoutAccounts.findByPartnerId(partnerId)
                .filter(PayoutAccount::isVerified)
                .map(PayoutAccount::getBin)
                .orElse(null);
    }

    private void publishCompleted(Payment p) {
        events.publish(
                RabbitExchanges.PAYMENT_EVENTS,
                RabbitExchanges.Routing.PAYMENT_COMPLETED,
                new PaymentCompletedEvent(
                        p.getId().toString(),
                        p.getOrderId().toString(),
                        p.getAmount(),
                        p.getPartnerAmount(),
                        p.getPlatformAmount()),
                "PAYMENT_COMPLETED"
        );
    }

    private void publishFailed(Payment p, String reason) {
        events.publish(
                RabbitExchanges.PAYMENT_EVENTS,
                RabbitExchanges.Routing.PAYMENT_FAILED,
                new PaymentFailedEvent(
                        p.getId().toString(),
                        p.getOrderId().toString(),
                        reason),
                "PAYMENT_FAILED"
        );
    }

    // ────────────────────────── DTOs ──────────────────────────

    public record InitiateInput(
            UUID orderId, UUID customerId, UUID partnerId,
            BigDecimal amount, String customerEmail, String customerIp,
            Payment.PaymentMethod paymentMethod, String walletToken,
            /** «Запомнить карту» на экране оплаты. */
            boolean saveCard
    ) {}

    public record InitiateOutcome(Payment payment, boolean newCreated) {}
    /** gatewayRefundId для повторного возврата уже возвращённого платежа. */
    public static final String ALREADY_REFUNDED = "already-refunded";

    public record RefundOutcome(UUID paymentId, String gatewayRefundId, BigDecimal partnerLedgerDebit) {}
}
