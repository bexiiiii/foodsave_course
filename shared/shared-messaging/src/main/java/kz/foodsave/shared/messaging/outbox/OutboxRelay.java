package kz.foodsave.shared.messaging.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Poller, который раз в N секунд забирает PENDING outbox-записи и публикует их в RabbitMQ.
 *
 * При 2+ репликах сервиса требуется внешний lock (ShedLock или Redisson) — каждый сервис
 * добавляет свой @SchedulerLock над методом relay() в локальном @Configuration.
 *
 * Backoff: 1s, 5s, 30s, 5m, 30m. После 8 попыток запись становится FAILED.
 */
@Component
@ConditionalOnProperty(prefix = "foodsave.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH_SIZE = 100;
    private static final int MAX_ATTEMPTS = 8;
    private static final Duration[] BACKOFF = {
            Duration.ofSeconds(1),
            Duration.ofSeconds(5),
            Duration.ofSeconds(30),
            Duration.ofMinutes(2),
            Duration.ofMinutes(5),
            Duration.ofMinutes(30),
            Duration.ofHours(2),
            Duration.ofHours(6)
    };

    private final OutboxRepository repo;
    private final RabbitTemplate rabbit;
    private final ObjectMapper mapper;
    private final boolean enabled;

    public OutboxRelay(@Lazy OutboxRepository repo,
                       RabbitTemplate rabbit,
                       ObjectMapper mapper,
                       @Value("${foodsave.outbox.enabled:true}") boolean enabled) {
        this.repo = repo;
        this.rabbit = rabbit;
        this.mapper = mapper;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${foodsave.outbox.poll-ms:2000}")
    @Transactional
    public void relay() {
        if (!enabled) return;
        try {
            List<OutboxEntry> batch = repo.lockBatchForSending(Instant.now(), PageRequest.of(0, BATCH_SIZE));
            for (OutboxEntry e : batch) {
                publishOne(e);
            }
        } catch (org.springframework.dao.DataAccessException tableMissing) {
            // Сервис может ещё не иметь outbox-таблицы — это нормально на этапе старта
            log.debug("outbox poll skipped: {}", tableMissing.getMessage());
        }
    }

    private void publishOne(OutboxEntry e) {
        try {
            JsonNode envelope = mapper.readTree(e.getPayload());
            rabbit.convertAndSend(e.getExchange(), e.getRoutingKey(), envelope);
            e.markSent();
            repo.save(e);
        } catch (RuntimeException ex) {
            int idx = Math.min(e.getAttemptCount(), BACKOFF.length - 1);
            if (e.getAttemptCount() + 1 >= MAX_ATTEMPTS) {
                e.markFailedFinal(ex.getMessage());
                log.error("outbox entry {} FAILED final after {} attempts: {}",
                        e.getId(), e.getAttemptCount() + 1, ex.getMessage());
            } else {
                e.markFailedRetry(ex.getMessage(), Instant.now().plus(BACKOFF[idx]));
                log.warn("outbox entry {} retry #{} in {}: {}",
                        e.getId(), e.getAttemptCount(), BACKOFF[idx], ex.getMessage());
            }
            repo.save(e);
        } catch (Exception serdeFatal) {
            e.markFailedFinal("Serde error: " + serdeFatal.getMessage());
            repo.save(e);
        }
    }
}
