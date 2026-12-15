package kz.foodsave.paymentservice.gateway;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Абстракция над платёжным шлюзом. Активная реализация выбирается свойством
 * {@code foodsave.payment.provider}: {@code freedompay} (по умолчанию) или {@code paylink}.
 */
public interface PaymentGateway {

    String name();

    /** БИН/ИИН платформы FoodSave у провайдера — получатель комиссии в split. */
    String platformTaxId();

    /**
     * Инициировать платёж со split на partner (partner_tax_id) и платформу (platform_tax_id).
     *
     * @param trackingId    наш UUID payment.id — передаём как tracking_id для последующего матчинга
     * @param totalAmount   полная сумма к оплате
     * @param partnerSplit  список рецепиентов с tax_id и долей
     * @return результат: либо REDIRECT (URL для покупателя), либо ошибка
     */
    InitiateResult initiate(InitiateRequest req);

    /** Верификация подписи входящего webhook (RSA-SHA256 в Paylink). */
    boolean verifyWebhookSignature(byte[] rawBody, String signatureHeader);

    /** Парсинг webhook payload в общий формат. */
    WebhookEvent parseWebhook(String rawBody);

    /** Refund (полный/частичный). */
    RefundResult refund(String gatewayTransactionId, BigDecimal amount, String reason);

    /**
     * Спросить провайдера, чем кончился платёж.
     *
     * <p>Вебхук — не гарантия: он может не дойти, прийти с опозданием или вовсе
     * не отправляться, пока адрес не прописан в кабинете мерчанта. Без опроса
     * оплаченный заказ навсегда остаётся в PENDING, и покупатель видит
     * «оплата не прошла» при списанных деньгах.</p>
     */
    StatusResult status(String gatewayTransactionId);

    // ────────────────────────── DTOs ──────────────────────────

    record SplitRecipient(String taxId, BigDecimal amount, String companyName) {}

    /**
     * Ответ на опрос статуса.
     *
     * @param known   удалось ли вообще получить ответ; false — провайдер недоступен
     *                или не знает такой платёж, трогать ничего нельзя
     * @param paid    деньги списаны
     * @param failed  платёж окончательно неуспешен
     */
    record StatusResult(boolean known, boolean paid, boolean failed, String code, String message) {
        public static StatusResult unknown() { return new StatusResult(false, false, false, null, null); }
        public static StatusResult paid(String code) { return new StatusResult(true, true, false, code, null); }
        public static StatusResult failed(String code, String message) {
            return new StatusResult(true, false, true, code, message);
        }
        /** Провайдер ответил, но платёж ещё в работе. */
        public static StatusResult pending() { return new StatusResult(true, false, false, null, null); }
    }

    /**
     * Wallet-оплата (Google Pay / Apple Pay). {@code type} — "google_pay" |
     * "apple_pay", {@code token} — сырой зашифрованный payment token, который
     * SDK кошелька выдал на устройстве; пробрасывается в Paylink как есть.
     */
    record WalletPayment(String type, String token) {}

    record InitiateRequest(
            UUID trackingId,
            BigDecimal totalAmount,
            String currency,
            String description,
            String customerEmail,
            String customerIpAddress,
            String returnUrl,
            String notificationUrl,
            List<SplitRecipient> split,
            WalletPayment wallet,
            boolean testMode,
            /** Просить у провайдера токен карты вместе с этим платежом. */
            boolean saveCard
    ) {}

    record InitiateResult(
            boolean success,
            String gatewayTransactionId,
            String redirectUrl,
            String errorCode,
            String errorMessage
    ) {
        public static InitiateResult ok(String txId, String redirectUrl) {
            return new InitiateResult(true, txId, redirectUrl, null, null);
        }
        public static InitiateResult fail(String code, String msg) {
            return new InitiateResult(false, null, null, code, msg);
        }
    }

    /** Внутреннее представление события webhook (после парсинга и signature verify). */
    record WebhookEvent(
            String gatewayTransactionId,   // transaction.uid
            String trackingId,             // наш payment.id который мы передавали
            String status,                 // successful | failed | pending | ...
            BigDecimal amount,
            String errorCode,
            String errorMessage,
            String externalEventId,        // gateway+tx+status для дедупа в БД
            /**
             * Сколько реально придёт на счёт мерчанта. Меньше суммы платежа
             * на комиссию эквайера; {@code null} — провайдер не сообщил.
             */
            BigDecimal netAmount,
            /**
             * Токен карты, если оплата шла с «запомнить карту». У FreedomPay это
             * {@code pg_recurring_profile} — выдаётся только вместе с успешным
             * платежом, отдельной привязки карты там нет.
             */
            CardToken cardToken
    ) {}

    /** Маска карты для списка «мои карты»: PAN и CVV не хранятся. */
    record CardToken(String token, String brand, String last4, Short expMonth, Short expYear, String holder) {}

    record RefundResult(boolean success, String gatewayRefundId, String errorMessage) {}
}
