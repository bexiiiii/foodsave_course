package kz.foodsave.adminplatform.application;

import kz.foodsave.adminplatform.domain.DeviceLink;
import kz.foodsave.adminplatform.domain.FraudSignal;
import kz.foodsave.adminplatform.domain.FraudStatus;
import kz.foodsave.adminplatform.domain.FraudThreshold;
import kz.foodsave.adminplatform.domain.Repositories.DeviceLinkRepository;
import kz.foodsave.adminplatform.domain.Repositories.FraudSignalRepository;
import kz.foodsave.adminplatform.domain.Repositories.FraudThresholdRepository;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.messaging.EventPublisher;
import kz.foodsave.shared.messaging.RabbitExchanges;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

@Service
@Transactional
public class FraudService {

    private static final String MULTI_ACCOUNT_KEY = "MULTI_ACCOUNT_DEVICE";

    /** Ниже этого счёта сигнал ждёт в очереди — выше него будит дежурного пушем. */
    private static final int ALERT_THRESHOLD = 70;

    private final FraudSignalRepository signals;
    private final FraudThresholdRepository thresholds;
    private final DeviceLinkRepository deviceLinks;
    private final AuditService audit;
    private final EventPublisher events;
    private final int defaultMultiAccount;

    public FraudService(FraudSignalRepository signals, FraudThresholdRepository thresholds,
                        DeviceLinkRepository deviceLinks, AuditService audit, EventPublisher events,
                        @Value("${foodsave.admin-platform.fraud.multi-account:3}") int defaultMultiAccount) {
        this.signals = signals;
        this.thresholds = thresholds;
        this.deviceLinks = deviceLinks;
        this.audit = audit;
        this.events = events;
        this.defaultMultiAccount = defaultMultiAccount;
    }

    public FraudSignal raise(String subjectType, String subjectId, String reason, int score, String detail) {
        FraudSignal saved = signals.save(new FraudSignal(subjectType, subjectId, reason, score, detail));
        if (score >= ALERT_THRESHOLD) {
            events.publish(RabbitExchanges.ADMIN_EVENTS, RabbitExchanges.Routing.FRAUD_SIGNAL_RAISED,
                    new kz.foodsave.shared.domain.event.fraud.FraudSignalRaisedEvent(
                            subjectType, subjectId, reason, score),
                    "FRAUD_SIGNAL_RAISED");
        }
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<FraudSignal> list(FraudStatus status, String subjectType, Pageable pageable) {
        if (status != null) return signals.findByStatusOrderByCreatedAtDesc(status, pageable);
        if (subjectType != null) return signals.findBySubjectTypeOrderByCreatedAtDesc(subjectType, pageable);
        return signals.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public FraudSignal get(UUID id) {
        return signals.findById(id).orElseThrow(() -> new NotFoundException("FraudSignal", id.toString()));
    }

    /** Блокировка/решение с одного экрана — обязательный комментарий. */
    public FraudSignal resolve(UUID id, FraudStatus status, UUID adminId, String comment) {
        FraudSignal s = get(id);
        s.resolve(status, adminId, comment);
        audit.record("FRAUD_" + status, "FRAUD_SIGNAL", id.toString(), null, null, comment);
        return s;
    }

    public long countOpen() {
        return signals.countByStatus(FraudStatus.NEW);
    }

    // ---------- Thresholds ----------

    public FraudThreshold upsertThreshold(String ruleKey, BigDecimal value, int windowDays,
                                          boolean enabled, UUID adminId) {
        FraudThreshold t = thresholds.findByRuleKey(ruleKey).orElse(null);
        if (t == null) {
            t = thresholds.save(new FraudThreshold(ruleKey, value, windowDays, adminId));
        } else {
            t.update(value, windowDays, enabled, adminId);
        }
        audit.record("FRAUD_THRESHOLD_SET", "FRAUD_THRESHOLD", ruleKey, null, value.toPlainString(), null);
        return t;
    }

    @Transactional(readOnly = true)
    public java.util.List<FraudThreshold> thresholds() {
        return thresholds.findAll();
    }

    // ---------- Device links + multi-account detection ----------

    /**
     * Зарегистрировать связь устройство→пользователь. При превышении порога числа
     * аккаунтов на одно устройство автоматически поднимается fraud-сигнал.
     */
    public void linkDevice(String deviceId, UUID userId) {
        boolean exists = deviceLinks.findByDeviceId(deviceId).stream()
                .anyMatch(l -> l.getUserId().equals(userId));
        if (!exists) {
            deviceLinks.save(new DeviceLink(deviceId, userId));
        }
        long count = deviceLinks.countByDeviceId(deviceId);
        int threshold = thresholds.findByRuleKey(MULTI_ACCOUNT_KEY)
                .map(t -> t.getThreshold().intValue()).orElse(defaultMultiAccount);
        if (count >= threshold) {
            raise("DEVICE", deviceId, "MULTI_ACCOUNT",
                    (int) count, count + " accounts on one device (threshold " + threshold + ")");
        }
    }

    public long deviceAccountCount(String deviceId) {
        return deviceLinks.countByDeviceId(deviceId);
    }
}
