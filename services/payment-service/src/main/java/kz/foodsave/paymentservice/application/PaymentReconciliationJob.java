package kz.foodsave.paymentservice.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Добивает платежи, по которым провайдер не прислал вебхук.
 *
 * <p>Вебхук доставляется «как получится»: он может не дойти из-за сети, прийти
 * с опозданием или не отправляться вовсе, пока адрес не прописан в кабинете
 * мерчанта. Без опроса деньги списаны, а заказ навсегда висит в PENDING —
 * покупателю это видно как «оплата не прошла».</p>
 *
 * <p>Нижняя граница возраста нужна, чтобы не дёргать провайдера, пока человек
 * ещё вводит карту; верхняя — чтобы не опрашивать до скончания веков давно
 * брошенные попытки.</p>
 */
@Component
public class PaymentReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);

    private final PaymentService payments;
    private final Duration minAge;
    private final Duration maxAge;

    public PaymentReconciliationJob(
            PaymentService payments,
            @Value("${foodsave.payment.reconcile.min-age:90s}") Duration minAge,
            @Value("${foodsave.payment.reconcile.max-age:24h}") Duration maxAge) {
        this.payments = payments;
        this.minAge = minAge;
        this.maxAge = maxAge;
        log.info("payment reconciliation armed: ages {}..{}", minAge, maxAge);
    }

    @Scheduled(fixedDelayString = "${foodsave.payment.reconcile.interval:60s}")
    public void run() {
        try {
            int resolved = payments.reconcilePending(minAge, maxAge);
            log.info("payment reconciliation run: closed {}", resolved);
        } catch (Exception e) {
            // Джоба не должна умирать насовсем из-за одной неудачной итерации.
            log.warn("payment reconciliation run failed: {}", e.getMessage());
        }
    }
}
