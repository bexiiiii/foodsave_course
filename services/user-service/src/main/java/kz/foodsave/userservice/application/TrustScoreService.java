package kz.foodsave.userservice.application;

import kz.foodsave.userservice.domain.TrustScoreLog;
import kz.foodsave.userservice.domain.TrustScoreLogRepository;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * FoodSave Trust Score: не просто cancellation %, а разные веса для разных
 * причин, эскалация ограничений вместо мгновенного бана, и ноль штрафа за то,
 * в чём покупатель не виноват (партнёр отменил, оплата не прошла).
 *
 * <p>Считать по одному заказу-эпизоду нельзя: один отменённый заказ из одного
 * даёт cancellation rate 100%, а банить за это нельзя. Эскалация ограничений
 * смотрит не на score, а на подряд идущие срывы выдачи за скользящее окно — так
 * человек с одним промахом не попадает под раздачу вместе с систематическим
 * нарушителем.</p>
 */
@Service
public class TrustScoreService {

    private static final Logger log = LoggerFactory.getLogger(TrustScoreService.class);
    private static final Duration DISRUPTION_WINDOW = Duration.ofDays(30);

    private final UserAccountRepository users;
    private final TrustScoreLogRepository log_;

    public TrustScoreService(UserAccountRepository users, TrustScoreLogRepository log) {
        this.users = users;
        this.log_ = log;
    }

    /** @param newStatus COMPLETED / CANCELLED_EARLY / CANCELLED_LATE / NO_SHOW / EXPIRED / PARTNER_CANCELLED */
    @Transactional
    public void onOrderStatusChanged(UUID customerId, UUID orderId, String newStatus) {
        int delta = switch (newStatus) {
            case "COMPLETED" -> 4;
            case "CANCELLED_EARLY" -> -1;
            case "CANCELLED_LATE" -> -5;
            case "NO_SHOW" -> -20;
            // EXPIRED (не оплатил) и PARTNER_CANCELLED — не вина покупателя.
            default -> 0;
        };
        if (delta == 0) return;
        // Повторная доставка того же события не должна снова менять рейтинг: двойной NO_SHOW
        // давал −40 и мог зря закрыть покупателю бронирование.
        if (orderId != null && log_.existsByOrderIdAndReason(orderId, newStatus)) return;

        UserAccount u = users.findById(customerId).orElse(null);
        if (u == null) {
            log.warn("trust score event for unknown user {}", customerId);
            return;
        }
        u.adjustTrust(delta);
        log_.save(new TrustScoreLog(customerId, orderId, delta, newStatus, u.getTrustScore()));

        if ("NO_SHOW".equals(newStatus) || "CANCELLED_LATE".equals(newStatus)) {
            escalateRestriction(u);
        }
        log.info("trust score {} {}: {} -> {}", customerId, newStatus, delta, u.getTrustScore());
    }

    /**
     * Первые два срыва выдачи — предупреждение только в trust score. Третий
     * подряд за 30 дней останавливает новые брони на 72 часа, четвёртый и
     * следующие — на 7 дней. Успешно забранный заказ обнуляет серию.
     */
    private void escalateRestriction(UserAccount u) {
        long consecutive = consecutiveDisruptions(u.getId());
        Duration restriction = switch ((int) Math.min(consecutive, 4)) {
            case 1, 2 -> null;
            case 3 -> Duration.ofHours(72);
            default -> Duration.ofDays(7);
        };
        if (restriction != null) {
            u.restrictUntil(Instant.now().plus(restriction));
        }
    }

    private long consecutiveDisruptions(UUID userId) {
        long count = 0;
        for (TrustScoreLog entry : log_.findByUserIdAndCreatedAtGreaterThanEqualOrderByCreatedAtDesc(
                userId, Instant.now().minus(DISRUPTION_WINDOW))) {
            if ("COMPLETED".equals(entry.getReason())) break;
            if ("NO_SHOW".equals(entry.getReason()) || "CANCELLED_LATE".equals(entry.getReason())) {
                count++;
            }
        }
        return count;
    }
}
